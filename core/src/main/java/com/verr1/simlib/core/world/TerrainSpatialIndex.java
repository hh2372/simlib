package com.verr1.simlib.core.world;

import java.util.HashMap;
import java.util.Map;

/** Persistent XZ tree. A missing child prevents a height-based rejection of its parent. */
final class TerrainSpatialIndex {
    record Page(int min, int max, long version, TerrainChunkData data, boolean approximate) {
        Page(int min,int max,long version,TerrainChunkData data) { this(min,max,version,data,false); }
    }
    static long key(int x,int z) { return ((long)x << 32) | (z & 0xffffffffL); }

    static final class Node {
        final Object[] children;
        final int min, max;
        final boolean complete;

        Node(Node old, int width, int slot, Object value) {
            children = old == null ? new Object[width*width] : old.children.clone();
            children[slot] = value;
            int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
            boolean known = true;
            for (Object child : children) {
                if (child instanceof Node n) {
                    lo = Math.min(lo,n.min);
                    hi = Math.max(hi,n.max);
                    known &= n.complete;
                } else if (child instanceof Page p) {
                    known &= !p.approximate;
                    lo = Math.min(lo,p.min);
                    hi = Math.max(hi,p.max);
                } else known = false;
            }
            min = lo;
            max = hi;
            complete = known;
        }

        Node child(int slot) { return (Node)children[slot]; }
    }

    private final Map<Long,Node>[] buckets;

    @SuppressWarnings("unchecked")
    TerrainSpatialIndex() { buckets = new Map[64]; }

    private static int bucket(long key) {
        return (int)((key * 0x9e3779b97f4a7c15L) >>> 58);
    }

    TerrainSpatialIndex(TerrainSpatialIndex old,int x,int z,Page page) {
        long key = key(x >> 6,z >> 6);
        int b = bucket(key);
        buckets = old.buckets.clone();
        Map<Long,Node> map = buckets[b] == null ? new HashMap<>() : new HashMap<>(buckets[b]);
        buckets[b] = map;
        int r = regionSlot(x,z), t = tileSlot(x,z);
        Node top = map.get(key), region = top == null ? null : top.child(r);
        Node tile = region == null ? null : region.child(t);
        tile = new Node(tile,4,slot(x,z),page);
        region = new Node(region,8,t,tile);
        map.put(key,new Node(top,2,r,region));
    }

    Node root(int x,int z) {
        long k = key(x >> 6,z >> 6);
        var map = buckets[bucket(k)];
        return map == null ? null : map.get(k);
    }

    static int regionSlot(int x,int z) { return ((x>>5)&1) | ((z>>4)&2); }
    static int tileSlot(int x,int z) { return ((x>>2)&7) | ((z&28)<<1); }
    static int slot(int x,int z) { return (x&3) | ((z&3)<<2); }

    interface Visitor { void accept(int x,int z,Page page); }
    void visit(Visitor visitor) {
        for (var bucket : buckets) if (bucket!=null) bucket.forEach((key,root) -> {
            int ox=(int)(key>>32)*64, oz=key.intValue()*64;
            for (int r=0;r<4;r++) {
                Node region=root.child(r);
                if (region==null) continue;
                for (int t=0;t<64;t++) {
                    Node tile=region.child(t);
                    if (tile==null) continue;
                    int x=ox+(r&1)*32+(t&7)*4, z=oz+(r>>1)*32+(t>>3)*4;
                    for (int s=0;s<16;s++) {
                        Page page=(Page)tile.children[s];
                        if (page!=null) visitor.accept(x+(s&3),z+(s>>2),page);
                    }
                }
            }
        });
    }

    Page page(int x,int z) {
        Node n = root(x,z);
        if (n != null) n = n.child(regionSlot(x,z));
        if (n != null) n = n.child(tileSlot(x,z));
        return n == null ? null : (Page)n.children[slot(x,z)];
    }
}
