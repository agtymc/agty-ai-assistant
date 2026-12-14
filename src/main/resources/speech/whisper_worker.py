"""Private stdin/stdout worker. Loads faster-whisper directly; never listens on a port."""
import base64
import contextlib
import importlib
import io
import json
import os
from pathlib import Path
import sys
import wave

MAX_REQUEST = 1_400_000
MAX_AUDIO = 16_000 * 2 * 31 + 44


def gpu_libraries():
    """Use CUDA wheels from the selected environment, like the reference GPU launcher."""
    directories = []
    for name in ("nvidia.cublas", "nvidia.cudnn"):
        try:
            with contextlib.redirect_stdout(sys.stderr):
                package = importlib.import_module(name)
            for root in package.__path__:
                for suffix in ("lib", "bin"):
                    directory = str(Path(root) / suffix)
                    if Path(directory).is_dir():
                        directories.append(directory)
        except ImportError:
            pass
    if sys.platform == "linux" and directories and not os.environ.get("AGTY_WHISPER_GPU_READY"):
        environment = dict(os.environ)
        environment["LD_LIBRARY_PATH"] = os.pathsep.join(directories + [environment.get("LD_LIBRARY_PATH", "")])
        environment["AGTY_WHISPER_GPU_READY"] = "1"
        os.execve(sys.executable, [sys.executable, "-u", "-B", str(Path(__file__).resolve())], environment)
    handles = []
    if os.name == "nt" and hasattr(os, "add_dll_directory"):
        handles = [os.add_dll_directory(directory) for directory in directories]
    return handles


def emit(output, value):
    output.write(json.dumps(value, ensure_ascii=False, separators=(",", ":")) + "\n")
    output.flush()


def warm_up(model):
    # Exercise decoder and Silero VAD before declaring readiness. VAD alone skips
    # decoding silence and leaves the expensive first GPU inference to the user.
    audio = io.BytesIO()
    with wave.open(audio, "wb") as wav:
        wav.setnchannels(1)
        wav.setsampwidth(2)
        wav.setframerate(16_000)
        wav.writeframes(bytes(32_000))
    for vad, beam in ((False, 5), (False, 1), (True, 5)):
        audio.seek(0)
        segments, _ = model.transcribe(audio, language="ru", vad_filter=vad,
                                       beam_size=beam, condition_on_previous_text=False)
        for _ in segments:
            pass  # faster-whisper inference is lazy; consume the generator.


def run(input_stream, output, factory=None):
    model = None
    for_line = input_stream.readline
    while True:
        line = for_line(MAX_REQUEST + 1)
        if not line:
            return
        request_id = None
        try:
            if len(line) > MAX_REQUEST:
                raise ValueError("Request too large")
            request = json.loads(line)
            request_id = request["id"]
            method = request["method"]
            if method == "load":
                if model is not None:
                    raise ValueError("Model already loaded")
                settings = request["settings"]
                allow_download = settings.get("allowDownload", False)
                if not allow_download:
                    os.environ["HF_HUB_OFFLINE"] = "1"
                os.environ["HF_HUB_DISABLE_TELEMETRY"] = "1"
                os.environ["HF_HUB_DISABLE_PROGRESS_BARS"] = "1"
                with contextlib.redirect_stdout(sys.stderr):
                    if factory is None:
                        try:
                            from faster_whisper import WhisperModel
                        except ImportError:
                            emit(output, {"id": request_id, "error": {"code": "DEPENDENCY_MISSING"}})
                            return
                        factory = WhisperModel
                    try:
                        model = factory(settings["model"], device=settings["device"],
                                        compute_type=settings["computeType"], local_files_only=not allow_download)
                    except Exception:
                        emit(output, {"id": request_id, "error": {"code": "MODEL_LOAD_FAILED"}})
                        return
                try:
                    with contextlib.redirect_stdout(sys.stderr):
                        warm_up(model)
                except Exception:
                    emit(output, {"id": request_id, "error": {"code": "WARMUP_FAILED"}})
                    return
                emit(output, {"id": request_id, "status": "ready", "engine": "faster-whisper", "model": settings["model"]})
            elif method == "transcribe" and model is not None:
                language = request["language"]
                if language not in ("ru", "en", "auto"):
                    raise ValueError("Invalid language")
                preview = request.get("preview", False)
                if type(preview) is not bool:
                    raise ValueError("Invalid preview mode")
                audio = base64.b64decode(request["audio"], validate=True)
                if not 44 < len(audio) <= MAX_AUDIO:
                    raise ValueError("Invalid audio size")
                with contextlib.redirect_stdout(sys.stderr):
                    segments, _ = model.transcribe(io.BytesIO(audio), language=None if language == "auto" else language,
                                                   vad_filter=True, beam_size=1 if preview else 5, condition_on_previous_text=False)
                    text = " ".join(segment.text.strip() for segment in segments).strip()
                if len(text) > 20_000:
                    raise ValueError("Transcription too long")
                emit(output, {"id": request_id, "text": text})
            else:
                raise ValueError("Invalid worker state or method")
        except Exception:
            # Never include audio, transcription, credentials or arbitrary exception bodies in diagnostics.
            emit(output, {"id": request_id, "error": {"code": "INFERENCE_FAILED" if model is not None else "INVALID_REQUEST"}})
            if len(line) > MAX_REQUEST:
                return


if __name__ == "__main__":
    dll_handles = gpu_libraries()
    run(sys.stdin, sys.stdout)
