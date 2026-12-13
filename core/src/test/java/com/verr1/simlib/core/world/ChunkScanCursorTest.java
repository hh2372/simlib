package com.verr1.simlib.core.world;

import java.util.HashSet;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChunkScanCursorTest {
    @Test void holesAndMidChunkUnloadsResumeWithoutSkipsOrDuplicates() {
        var scan = new ChunkScanCursor(-18, -2, -1, 17, 2, 22);
        var seen = new HashSet<Integer>();
        int misses = 0;
        while (scan.hasNext()) {
            int x = scan.x(), y = scan.y(), z = scan.z();
            if (misses < 2 && ((x == -17 && z == -1) || (x == 0 && z == 0))) {
                misses++;
                scan.deferChunk();
                continue;
            }
            assertTrue(x >= -18 && x < 17 && y >= -2 && y < 2 && z >= -1 && z < 22);
            assertTrue(seen.add((x + 18) * 1000 + (y + 2) * 100 + z));
            scan.advance();
        }
        assertEquals(2, misses);
        assertEquals(35 * 4 * 23, seen.size());
    }

    @Test void unavailableChunkYieldsAndDoesNotBlockOthers() {
        var scan = new ChunkScanCursor(0, 0, 0, 17, 1, 1);
        assertTrue(scan.deferChunk());
        assertEquals(16, scan.x());
        scan.advance();
        assertEquals(0, scan.x());
        assertFalse(scan.deferChunk());
        assertFalse(scan.deferChunk());
        for (int i = 0; i < 16; i++) scan.advance();
        assertFalse(scan.hasNext());
        assertFalse(new ChunkScanCursor(1, 1, 1, 1, 1, 1).hasNext());
    }
}
