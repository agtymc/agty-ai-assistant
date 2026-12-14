import base64
import importlib.util
import io
import json
from pathlib import Path
import unittest
from unittest.mock import patch
from types import SimpleNamespace

SCRIPT = Path(__file__).resolve().parents[2] / "src/main/resources/speech/whisper_worker.py"
spec = importlib.util.spec_from_file_location("whisper_worker", SCRIPT)
worker = importlib.util.module_from_spec(spec)
spec.loader.exec_module(worker)


class WhisperWorkerTest(unittest.TestCase):
    def run_worker(self, requests, factory):
        output = io.StringIO()
        with patch.dict("os.environ", {}, clear=False):
            worker.run(io.StringIO("".join(json.dumps(value) + "\n" for value in requests)), output, factory)
        return [json.loads(line) for line in output.getvalue().splitlines()]

    def load(self, allow=False):
        return {"id": 1, "method": "load", "settings": {"model": "small", "device": "cpu", "computeType": "int8", "allowDownload": allow}}

    def test_loads_once_and_transcribes_repeatedly_with_real_library_contract(self):
        constructed = []
        calls = []
        class Model:
            def transcribe(self, audio, **kwargs):
                calls.append((audio.read(), kwargs))
                return iter([SimpleNamespace(text=" Ассистент! "), SimpleNamespace(text=" Исправь текст. ")]), None
        def factory(name, **kwargs):
            constructed.append((name, kwargs))
            print("A library message must not corrupt protocol stdout")
            return Model()
        audio = b"RIFF" + bytes(640)
        responses = self.run_worker([self.load(), *[{"id": i, "method": "transcribe", "language": "auto", "audio": base64.b64encode(audio).decode()} for i in (2, 3)]], factory)
        self.assertEqual(len(constructed), 1)
        self.assertEqual(constructed[0], ("small", {"device": "cpu", "compute_type": "int8", "local_files_only": True}))
        self.assertEqual(responses[0]["status"], "ready")
        self.assertEqual(responses[1]["text"], "Ассистент! Исправь текст.")
        self.assertEqual(responses[2]["id"], 3)
        self.assertEqual(len(calls), 5)
        self.assertFalse(calls[0][1]["vad_filter"])
        self.assertFalse(calls[1][1]["vad_filter"])
        self.assertEqual(calls[1][1]["beam_size"], 1)
        self.assertTrue(calls[2][1]["vad_filter"])
        self.assertEqual(calls[3], (audio, {"language": None, "vad_filter": True, "beam_size": 5, "condition_on_previous_text": False}))

    def test_downloads_are_only_allowed_by_explicit_setting(self):
        captured = []
        def factory(name, **kwargs):
            captured.append(kwargs)
            return SimpleNamespace(transcribe=lambda *args, **kwargs: (iter([]), None))
        self.run_worker([self.load(True)], factory)
        self.assertFalse(captured[0]["local_files_only"])

    def test_load_failure_does_not_expose_exception_data(self):
        def factory(*args, **kwargs):
            raise RuntimeError("credential or private data")
        responses = self.run_worker([self.load()], factory)
        self.assertEqual(responses, [{"id": 1, "error": {"code": "MODEL_LOAD_FAILED"}}])

    def test_invalid_audio_is_rejected_without_entering_model(self):
        class Model:
            def transcribe(self, *args, **kwargs):
                return iter([]), None  # Only the three warm-up requests may reach the model.
        responses = self.run_worker([self.load(), {"id": 2, "method": "transcribe", "language": "ru", "audio": "!bad!"}], lambda *args, **kwargs: Model())
        self.assertEqual(responses[1]["error"]["code"], "INFERENCE_FAILED")

    def test_ready_is_not_emitted_before_lazy_warmup_finishes(self):
        output = io.StringIO()
        visited = []
        class Model:
            def transcribe(self, audio, **kwargs):
                def segments():
                    self_test.assertEqual(output.getvalue(), "")
                    visited.append(kwargs["vad_filter"])
                    yield SimpleNamespace(text="Ignored warmup text")
                return segments(), None
        self_test = self
        worker.run(io.StringIO(json.dumps(self.load()) + "\n"), output, lambda *args, **kwargs: Model())
        self.assertEqual(visited, [False, False, True])
        self.assertEqual(json.loads(output.getvalue())["status"], "ready")
        self.assertNotIn("text", json.loads(output.getvalue()))

    def test_lazy_warmup_failure_never_reports_ready(self):
        class Model:
            def transcribe(self, *args, **kwargs):
                def segments():
                    raise RuntimeError("Private GPU error")
                    yield
                return segments(), None
        responses = self.run_worker([self.load()], lambda *args, **kwargs: Model())
        self.assertEqual(responses, [{"id": 1, "error": {"code": "WARMUP_FAILED"}}])

    def test_thirty_second_window_fits_the_bounded_protocol(self):
        sizes = []
        class Model:
            def transcribe(self, audio, **kwargs):
                sizes.append(len(audio.read()))
                return iter([SimpleNamespace(text="Полная длинная фраза.")]), None
        audio = b"RIFF" + bytes(44 + 16000 * 2 * 30 - 4)
        responses = self.run_worker([self.load(), {"id": 2, "method": "transcribe", "language": "ru", "audio": base64.b64encode(audio).decode()}], lambda *args, **kwargs: Model())
        self.assertEqual(responses[1]["text"], "Полная длинная фраза.")
        self.assertEqual(sizes[-1], len(audio))

    def test_previews_use_fast_decoding_but_finals_keep_the_original_beam(self):
        beams = []
        class Model:
            def transcribe(self, audio, **kwargs):
                beams.append(kwargs["beam_size"])
                return iter([SimpleNamespace(text="Текст")]), None
        audio = base64.b64encode(b"RIFF" + bytes(640)).decode()
        replies = self.run_worker([self.load(),
            {"id": 2, "method": "transcribe", "language": "ru", "audio": audio, "preview": True},
            {"id": 3, "method": "transcribe", "language": "ru", "audio": audio}], lambda *args, **kwargs: Model())
        self.assertEqual(beams, [5, 1, 5, 1, 5])
        self.assertEqual(replies[-1]["text"], "Текст")

    def test_request_before_loading_model_is_rejected(self):
        responses = self.run_worker([{"id": 1, "method": "transcribe"}], object())
        self.assertEqual(responses[0]["error"]["code"], "INVALID_REQUEST")

    def test_oversized_protocol_line_is_bounded(self):
        output = io.StringIO()
        worker.run(io.StringIO("x" * (worker.MAX_REQUEST + 2)), output, object())
        self.assertEqual(json.loads(output.getvalue())["error"]["code"], "INVALID_REQUEST")


if __name__ == "__main__":
    unittest.main()
