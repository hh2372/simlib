package com.verr1.simlib.core.world;

import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.propagation.*;
import com.verr1.simlib.core.sensor.SensorMaterialProfile;
import static com.verr1.simlib.core.world.TerrainSpatialIndex.*;

/** One immutable tree per capture. Crossing an empty cell advances to its exit plane. */
final class TerrainQuerySnapshot {
    final TerrainSpatialIndex tree;
    private final TerrainStore store;

    TerrainQuerySnapshot(TerrainSpatialIndex tree,TerrainStore store) {
        this.tree = tree;
        this.store = store;
    }

    String material(Vec3d pos,Vec3d direction) {
        int x = coord(pos.x(),direction.x()), y = coord(pos.y(),direction.y()), z = coord(pos.z(),direction.z());
        Page p = tree.page(x>>4,z>>4);
        if (p == null || p.data() == null) return SensorMaterialProfile.DEFAULT_ID;
        return switch (p.data().material(x,y,z)) {
            case 1 -> p.data().material(x,y+1,z)==0 ? SensorMaterialProfile.SOIL_ID : SensorMaterialProfile.ROCK_ID;
            case 2 -> SensorMaterialProfile.VEGETATION_ID;
            case 3 -> SensorMaterialProfile.WATER_ID;
            default -> SensorMaterialProfile.DEFAULT_ID;
        };
    }

    private static int coord(double value,double delta) {
        double nearest = Math.rint(value);
        if (Math.abs(value-nearest) < 1e-8) return (int)nearest - (delta < 0 ? 1 : 0);
        return (int)Math.floor(value);
    }

    private static double exit(int cell,int size,double origin,double inverse) {
        if (!Double.isFinite(inverse)) return Double.POSITIVE_INFINITY;
        return ((cell & -size) + (inverse < 0 ? 0.0 : size) - origin)*inverse;
    }

    private static boolean clear(int lo,int hi,double y,double endY) {
        return lo > hi || Math.min(y,endY) >= hi+1.0 || Math.max(y,endY) < lo;
    }

    OcclusionHit trace(Vec3d a, Vec3d b, double threshold) {
        double dx=b.x()-a.x(), dy=b.y()-a.y(), dz=b.z()-a.z();
        double length=Math.sqrt(dx*dx+dy*dy+dz*dz);
        if (threshold > 1 || !Double.isFinite(length) || length <= OcclusionMath.EPSILON)
            return OcclusionHit.NONE;
        double ix=1/dx, iy=1/dy, iz=1/dz;
        double gap = Double.POSITIVE_INFINITY, t = 0, previous = -1;
        int lastX = Integer.MIN_VALUE, lastZ = Integer.MIN_VALUE;
        Page page = null;
        while (t <= 1.0) {
            // A rounded boundary must never trap a query on the same plane.
            if (!(t > previous))
                return new OcclusionHit(OccluderType.NONE,null,Double.POSITIVE_INFINITY,Math.min(gap,t*length));
            previous = t;
            double y = a.y()+dy*t;
            int x=coord(a.x()+dx*t,dx), z=coord(a.z()+dz*t,dz), by=coord(y,dy);
            int cx=x>>4, cz=z>>4;
            if (cx != lastX || cz != lastZ) {
                Node n = tree.root(cx,cz);
                int size = 1024;
                while (true) {
                    double end = Math.min(exit(x,size,a.x(),ix),exit(z,size,a.z(),iz));
                    if (n == null || (n.complete && clear(n.min,n.max,y,a.y()+dy*Math.min(end,1)))) {
                        if (n == null) gap = Math.min(gap,t*length);
                        t = end;
                        break;
                    }
                    if (size == 64) {
                        page = (Page)n.children[slot(cx,cz)];
                        lastX=cx;
                        lastZ=cz;
                        break;
                    }
                    n = n.child(size == 1024 ? regionSlot(cx,cz) : tileSlot(cx,cz));
                    size = size == 1024 ? 512 : 64;
                }
                if (cx != lastX || cz != lastZ) continue;
                double end = Math.min(exit(x,16,a.x(),ix),exit(z,16,a.z(),iz));
                if (page != null && page.approximate()) gap = Math.min(gap,t*length);
                if (page != null && clear(page.min(),page.max(),y,a.y()+dy*Math.min(end,1))) {
                    t = end;
                    continue;
                }
                if (page == null || page.data() == null) {
                    gap = Math.min(gap,t*length);
                    if (page != null && store != null) store.prefetch(cx,cz);
                    t = end;
                    continue;
                }
                if (store != null) store.touch(cx,cz);
                if (dy==0 && (dx==0 || dz==0)) {
                    boolean alongX=dz==0;
                    boolean forward=alongX ? dx>0 : dz>0;
                    int axis=alongX ? x : z;
                    int row=page.data().section(by).row(by,alongX ? z : x,alongX);
                    int skip=t==0 ? 1 : 0;
                    int local=axis & 15;
                    row &= forward ? 0xffff << (local+skip) : 0xffff >>> (15-local+skip);
                    if (row!=0) {
                        int cell=(axis & ~15)+(forward ? Integer.numberOfTrailingZeros(row)
                                : 31-Integer.numberOfLeadingZeros(row));
                        double origin=alongX ? a.x() : a.z();
                        double distance=forward ? cell-origin : origin-(cell+1.0);
                        if (distance<=length) {
                            if (alongX) x=cell; else z=cell;
                            return new OcclusionHit(OccluderType.TERRAIN,"terrain:"+x+":"+by+":"+z,
                                    Math.max(0,distance),gap);
                        }
                    }
                    t=end;
                    continue;
                }
            }
            TerrainSection section = page.data().section(by);
            int step = 16;
            if (!section.empty()) {
                long mask = section.mask(TerrainSection.brick(x,by,z));
                step = mask == 0 ? 4 : 1;
                if (t > 0 && (mask == -1L || (mask & (1L << TerrainSection.bit(x,by,z))) != 0)) {
                    return new OcclusionHit(OccluderType.TERRAIN,"terrain:"+x+":"+by+":"+z,t*length,gap);
                }
            }
            t = Math.min(exit(by,step,a.y(),iy),Math.min(exit(x,step,a.x(),ix),exit(z,step,a.z(),iz)));
        }
        return Double.isFinite(gap) ? new OcclusionHit(OccluderType.NONE,null,Double.POSITIVE_INFINITY,gap)
                : OcclusionHit.NONE;
    }
}
