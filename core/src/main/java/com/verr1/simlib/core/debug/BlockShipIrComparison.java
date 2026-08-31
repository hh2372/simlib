package com.verr1.simlib.core.debug;

/** Runs both capture channels, writes paired/diff PNGs, and fails on a face/color mismatch. */
public final class BlockShipIrComparison {
    private BlockShipIrComparison() {
    }

    public static void main(String[] args) throws Exception {
        BlockShipIrCaptureSupport.Options options = BlockShipIrCaptureSupport.parseOptions(args);
        BlockShipIrCaptureSupport.ComparisonRun result =
                BlockShipIrCaptureSupport.runComparison(options);
        System.out.println("block-ship IR comparison pass=" + result.pass()
                + " views=" + result.views().size()
                + " actualOnly=" + result.actualOnlyPixels()
                + " theoryOnly=" + result.theoryOnlyPixels()
                + " darkInterior=" + result.darkInteriorPixels()
                + " interiorMismatch=" + result.interiorRadianceMismatchPixels()
                + " rmse=" + result.normalizedRmse()
                + " output=" + options.output());
        if (!result.pass() && !options.allowMismatch()) {
            throw new IllegalStateException(
                    "block-ship actual IR differs from theory; inspect comparison.json and diff PNGs"
            );
        }
    }
}
