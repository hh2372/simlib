package com.verr1.simlib.core.radar;

public enum RadarWaveform {
    /** Unmodulated continuous wave: amplitude and Doppler, but no physical absolute range measurement. */
    CW,
    /** Frequency-modulated continuous wave: range and Doppler are both observable. */
    FMCW
}
