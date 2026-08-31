package com.verr1.simlib.core.infrared;

/** Precomputed center-band Planck response normalized to 300 K. */
public final class InfraredRadianceLut {
    private static final int MIN_K = 100;
    private static final int MAX_K = 2500;
    private static final double[][] VALUES = new double[IrBand.values().length][MAX_K - MIN_K + 1];
    private static final double C2 = 1.438776877e-2;

    static {
        for (IrBand band : IrBand.values()) {
            double wavelength = band == IrBand.MWIR ? 4.0e-6 : 10.0e-6;
            double reference = response(wavelength, 300.0);
            for (int kelvin = MIN_K; kelvin <= MAX_K; kelvin++) {
                VALUES[band.ordinal()][kelvin - MIN_K] = response(wavelength, kelvin) / reference;
            }
        }
    }

    private InfraredRadianceLut() {
    }

    public static double relativeRadiance(double temperatureKelvin, IrBand band) {
        if (!Double.isFinite(temperatureKelvin) || temperatureKelvin <= 0.0) {
            return 0.0;
        }
        IrBand effectiveBand = band == null ? IrBand.LWIR : band;
        double clamped = Math.max(MIN_K, Math.min(MAX_K, temperatureKelvin));
        int lower = (int) Math.floor(clamped);
        int upper = Math.min(MAX_K, lower + 1);
        double fraction = clamped - lower;
        double left = VALUES[effectiveBand.ordinal()][lower - MIN_K];
        double right = VALUES[effectiveBand.ordinal()][upper - MIN_K];
        return left + (right - left) * fraction;
    }

    private static double response(double wavelengthMeters, double kelvin) {
        double exponent = C2 / (wavelengthMeters * kelvin);
        return 1.0 / (Math.pow(wavelengthMeters, 5.0) * Math.expm1(exponent));
    }
}
