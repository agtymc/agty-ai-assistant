package org.agty.aiassistant.speech;

/** RMS level in dBFS for signed little-endian PCM16; silence is clamped to -96 dBFS. */
public final class PcmLevel {
    private PcmLevel() { }
    public static double decibels(byte[] pcm, int length) {
        if (length <= 0 || length > pcm.length || length % 2 != 0)
            throw new IllegalArgumentException("Нужны целые PCM16-сэмплы.");
        long power = 0;
        for (int i = 0; i < length; i += 2) {
            int sample = (short) ((pcm[i] & 255) | pcm[i + 1] << 8);
            power += (long) sample * sample;
        }
        double rms = Math.sqrt(power / (length / 2.0));
        return rms == 0 ? -96 : Math.max(-96, 20 * Math.log10(rms / 32768));
    }
}
