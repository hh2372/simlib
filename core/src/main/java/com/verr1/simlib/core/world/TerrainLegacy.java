package com.verr1.simlib.core.world;

import java.util.*;

/** Explicit lossy adapter between the old cell API and v3. No live data flows through it. */
final class TerrainLegacy {
    private TerrainLegacy() {}
    static final long IMPORTED = Long.MIN_VALUE;

    static TerrainChunkData expand(LodTerrainChunk chunk) {
        Map<Integer,byte[]> sections=new TreeMap<>();
        for (var cell:chunk.cells()) {
            int sy=cell.cellY()>>2;
            byte[] data=sections.computeIfAbsent(sy,k -> new byte[4096]);
            int type=switch(cell.type()) {
                case EMPTY -> 0;
                case CANOPY -> 2;
                case FLUID -> 3;
                default -> 1;
            };
            for (int i=0;i<64;i++) {
                int x=i&3,z=(i>>2)&3,y=i>>4;
                int bit=(x>>1)|(y&2)|((z&2)<<1);
                if ((cell.subcellMask() & (1<<bit))!=0)
                    data[LodTerrainSnapshot.blockIndex(cell.localCellX()*4+x,cell.cellY()*4+y,
                            cell.localCellZ()*4+z)]=(byte)type;
            }
        }
        int min=Collections.min(sections.isEmpty()?List.of(0):sections.keySet());
        int max=Collections.max(sections.isEmpty()?List.of(0):sections.keySet());
        List<LodTerrainSnapshot.Section> list=new ArrayList<>();
        sections.forEach((sy,data) -> list.add(new LodTerrainSnapshot.Section(sy,data)));
        return TerrainChunkData.from(new LodTerrainSnapshot.Chunk(chunk.worldId(),chunk.chunkX(),chunk.chunkZ(),
                min*16,(max+1)*16,list));
    }

    static LodTerrainChunk reduce(String world,int x,int z,TerrainChunkData chunk) {
        List<LodTerrainSnapshot.Section> sections=new ArrayList<>();
        for (int i=0;i<chunk.sections.length;i++) {
            var section=chunk.sections[i];
            if (section.empty()) continue;
            byte[] data=new byte[4096];
            for (int j=0;j<4096;j++) data[j]=(byte)section.material(j,j>>8,j>>4);
            sections.add(new LodTerrainSnapshot.Section(chunk.base+i,data));
        }
        return LodTerrainSnapshotParser.parseChunk(new LodTerrainSnapshot.Chunk(world,x,z,chunk.base*16,
                (chunk.base+chunk.sections.length)*16,sections));
    }
}
