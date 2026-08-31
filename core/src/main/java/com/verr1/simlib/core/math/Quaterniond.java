package com.verr1.simlib.core.math;

public record Quaterniond(double x, double y, double z, double w) {
    public static final Quaterniond IDENTITY = new Quaterniond(0.0, 0.0, 0.0, 1.0);
}
