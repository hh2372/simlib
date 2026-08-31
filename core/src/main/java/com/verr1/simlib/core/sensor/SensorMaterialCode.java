package com.verr1.simlib.core.sensor;

/** Compact built-in material encoding used by terrain LOD storage. */
public final class SensorMaterialCode {
    public static final int DEFAULT = 0;
    public static final int METAL = 1;
    public static final int ROCK = 2;
    public static final int SOIL = 3;
    public static final int VEGETATION = 4;
    public static final int WATER = 5;
    public static final int GLASS = 6;
    public static final int COMPOSITE = 7;

    private SensorMaterialCode() {
    }

    public static int encode(String id) {
        if (id == null) {
            return DEFAULT;
        }
        return switch (id) {
            case SensorMaterialProfile.METAL_ID -> METAL;
            case SensorMaterialProfile.ROCK_ID -> ROCK;
            case SensorMaterialProfile.SOIL_ID -> SOIL;
            case SensorMaterialProfile.VEGETATION_ID -> VEGETATION;
            case SensorMaterialProfile.WATER_ID -> WATER;
            case SensorMaterialProfile.GLASS_ID -> GLASS;
            case SensorMaterialProfile.COMPOSITE_ID -> COMPOSITE;
            default -> DEFAULT;
        };
    }

    public static String decode(int code) {
        return switch (code & 0xff) {
            case METAL -> SensorMaterialProfile.METAL_ID;
            case ROCK -> SensorMaterialProfile.ROCK_ID;
            case SOIL -> SensorMaterialProfile.SOIL_ID;
            case VEGETATION -> SensorMaterialProfile.VEGETATION_ID;
            case WATER -> SensorMaterialProfile.WATER_ID;
            case GLASS -> SensorMaterialProfile.GLASS_ID;
            case COMPOSITE -> SensorMaterialProfile.COMPOSITE_ID;
            default -> SensorMaterialProfile.DEFAULT_ID;
        };
    }
}
