package com.verr1.simlib.core.debug;

/** Writes the independent six-neighbour/unit-face theoretical block-ship IR PNGs. */
public final class BlockShipIrTheoryCapture {
    private BlockShipIrTheoryCapture() {
    }

    public static void main(String[] args) throws Exception {
        BlockShipIrCaptureSupport.Options options = BlockShipIrCaptureSupport.parseOptions(args);
        BlockShipIrCaptureSupport.ChannelRun result = BlockShipIrCaptureSupport.runTheory(options);
        System.out.println("theory block-ship IR frames=" + result.frames().size()
                + " output=" + result.directory());
    }
}
