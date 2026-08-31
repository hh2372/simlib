package com.verr1.simlib.core.lod;


import com.verr1.simlib.core.world.AnvilTerrainLodBaker;
import com.verr1.simlib.core.world.LodTerrainCell;
import com.verr1.simlib.core.world.LodTerrainChunk;
import java.nio.file.Path;
import java.util.List;

public final class BedrockDiagnostic {
    public static void main(String[] args) {
        String regionDir = args.length > 0 ? args[0] : "e:/mod/modsself/run/saves/新的世界/region";
        int chunkX = args.length > 1 ? Integer.parseInt(args[1]) : 0;
        int chunkZ = args.length > 2 ? Integer.parseInt(args[2]) : 0;
        int checkCellY = args.length > 3 ? Integer.parseInt(args[3]) : -16;

        Path regionPath = Path.of(regionDir);
        System.out.println("=== Bedrock Layer Diagnostic ===");
        System.out.println("Region dir: " + regionPath.toAbsolutePath());
        System.out.println("Chunk: (" + chunkX + ", " + chunkZ + ")");
        System.out.println("Target cellY (bedrock): " + checkCellY);
        System.out.println();

        var baked = AnvilTerrainLodBaker.bakeChunk("main", regionPath, chunkX, chunkZ);
        if (baked.isEmpty()) {
            System.out.println("ERROR: Could not bake chunk (" + chunkX + ", " + chunkZ + ")");
            return;
        }

        LodTerrainChunk chunk = baked.get();
        System.out.println("Chunk baked: " + chunk.chunkX() + ", " + chunk.chunkZ());
        System.out.println("Total cells: " + chunk.cells().size());

        List<LodTerrainCell> bedrockCells = chunk.cells().stream()
                .filter(c -> c.cellY() == checkCellY)
                .toList();

        System.out.println("Cells at cellY=" + checkCellY + " (blocks Y=" + (checkCellY * 4) + " to " + (checkCellY * 4 + 3) + "): " + bedrockCells.size());
        System.out.println();

        if (bedrockCells.size() < 16) {
            System.out.println("*** WARNING: Missing cells! Expected 16 (4x4 grid), got " + bedrockCells.size() + " ***");
            System.out.println("Missing at localCellX/localCellZ positions:");
            boolean[][] covered = new boolean[4][4];
            for (LodTerrainCell c : bedrockCells) {
                covered[c.localCellX()][c.localCellZ()] = true;
            }
            for (int lx = 0; lx < 4; lx++) {
                for (int lz = 0; lz < 4; lz++) {
                    if (!covered[lx][lz]) {
                        System.out.println("  MISSING: localCellX=" + lx + ", localCellZ=" + lz
                                + " (world X=" + (chunkX * 16 + lx * 4) + "-" + (chunkX * 16 + lx * 4 + 3)
                                + ", Z=" + (chunkZ * 16 + lz * 4) + "-" + (chunkZ * 16 + lz * 4 + 3) + ")");
                    }
                }
            }
            System.out.println();
        }

        System.out.println("%-4s %-4s %-8s %-3s %-5s %-7s %-7s %-10s %s".formatted(
                "lcX", "lcZ", "type", "sR", "oR", "sfcCov", "sfcYMin", "sfcYMax", "subMask"));
        System.out.println("-".repeat(75));
        for (LodTerrainCell cell : bedrockCells) {
            String maskBinary = String.format("%8s", Integer.toBinaryString(cell.subcellMask()))
                    .replace(' ', '0');
            System.out.println("%-4d %-4d %-8s %4.2f %6.2f %7.2f %7d %7d %s".formatted(
                    cell.localCellX(),
                    cell.localCellZ(),
                    cell.type(),
                    cell.solidRatio(),
                    cell.opaqueRatio(),
                    cell.surfaceCoverage(),
                    cell.surfaceYMin(),
                    cell.surfaceYMax(),
                    maskBinary
            ));
        }

        // Check if bottom 2x2x2 subcell is fully covered
        System.out.println();
        System.out.println("=== Bottom subcell (sy=0, Y=" + (checkCellY * 4) + "-" + (checkCellY * 4 + 1) + ") coverage ===");
        System.out.println("Bit layout: bit0=(sx=0,sy=0,sz=0) bit1=(1,0,0) bit2=(0,1,0) bit3=(1,1,0) bit4=(0,0,1) bit5=(1,0,1) bit6=(0,1,1) bit7=(1,1,1)");
        System.out.println("Bottom plane bits: [0,1,4,5]");
        System.out.println();
        System.out.println("%-4s %-4s %s".formatted("lcX", "lcZ", "bottom covered?"));
        System.out.println("-".repeat(30));
        int total = 0;
        int coveredCount = 0;
        for (int lx = 0; lx < 4; lx++) {
            for (int lz = 0; lz < 4; lz++) {
                total++;
                final int flx = lx;
                final int flz = lz;
                LodTerrainCell cell = bedrockCells.stream()
                        .filter(c -> c.localCellX() == flx && c.localCellZ() == flz)
                        .findFirst().orElse(null);
                if (cell == null) {
                    System.out.println("%-4d %-4d MISSING".formatted(lx, lz));
                    continue;
                }
                int mask = cell.subcellMask();
                boolean bottomCovered = ((mask & 1) != 0) && ((mask & 2) != 0)
                        && ((mask & 16) != 0) && ((mask & 32) != 0);
                if (bottomCovered) coveredCount++;
                System.out.println("%-4d %-4d %s (mask=0x%02X bits=%s)".formatted(
                        lx, lz,
                        bottomCovered ? "YES" : "NO ",
                        mask,
                        String.format("%8s", Integer.toBinaryString(mask)).replace(' ', '0')
                ));
            }
        }
        System.out.println();
        System.out.println("Bottom coverage: " + coveredCount + "/" + total + " cell columns fully covered at bottom");
    }
}
