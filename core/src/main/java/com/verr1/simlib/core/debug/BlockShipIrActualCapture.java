package com.verr1.simlib.core.debug;

/** Writes 1024×1024 multi-angle PNGs from the production IR frame engine. */
public final class BlockShipIrActualCapture {
    private BlockShipIrActualCapture() {
    }

    public static void main(String[] args) throws Exception {
        BlockShipIrCaptureSupport.Options options = BlockShipIrCaptureSupport.parseOptions(args);
        BlockShipIrCaptureSupport.ChannelRun result = BlockShipIrCaptureSupport.runActual(options);
        System.out.println("actual block-ship IR frames=" + result.frames().size()
                + " output=" + result.directory());
    }
}
