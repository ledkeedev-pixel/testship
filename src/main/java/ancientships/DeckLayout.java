package ancientships;

import java.util.*;

/**
 * Tesselates the actual horizontal model faces into world-axis-aligned
 * Happy Ghast cubes. Big squares in the interior, fine squares at edges,
 * stairs and raised objects. No rotating large bounding boxes.
 */
final class DeckLayout {
    record Region(double minSide, double maxSide, double minForward, double maxForward, double height) {
        Region {
            if (!Double.isFinite(minSide) || !Double.isFinite(maxSide) || !Double.isFinite(minForward)
                    || !Double.isFinite(maxForward) || !Double.isFinite(height)
                    || maxSide <= minSide || maxForward <= minForward
                    || maxSide - minSide > 64 || maxForward - minForward > 128)
                throw new IllegalArgumentException("Invalid deck region");
        }
        boolean contains(double side, double forward) {
            return side >= minSide - 1e-7 && side <= maxSide + 1e-7
                    && forward >= minForward - 1e-7 && forward <= maxForward + 1e-7;
        }
        double width() { return maxSide - minSide; }
        double length() { return maxForward - minForward; }
        double reach() {
            return Math.hypot(Math.max(Math.abs(minSide), Math.abs(maxSide)),
                    Math.max(Math.abs(minForward), Math.abs(maxForward)));
        }
    }
    /** x/z offsets are in WORLD axes, relative to the ship origin. */
    record Tile(double x, double z, double height, double size) {}
    record Layout(List<Tile> tiles, double resolution) {}
    record HullSample(double side, double forward, double height) {}
    static final int MAX_TILES = 256;
    private DeckLayout() {}

    static double preferredResolution(List<Region> regions, boolean small) {
        // The 1/4-block grid on small boats prevents small seat/rail surfaces
        // from being swallowed by the grid. Bigger ships use 1/2 block edges.
        double resolution = small ? 0.25 : 0.5;
        for (double step : new double[]{0.25,0.375,0.5,0.625,0.75,1.0}) {
            if(step<resolution)continue;
            boolean adequate=true;
            // Fix the grid for this ship across its whole turning range, rather
            // than frequently swapping resolutions near the collider budget.
            for(double yaw=0;yaw<90;yaw+=2.5) {
                List<Tile> t=raster(regions,yaw,step);
                if(t.isEmpty()||t.size()>MAX_TILES-4){adequate=false;break;}
            }
            if(adequate)return step;
        }
        return 1.0;
    }

    static Layout layout(List<Region> regions,double yaw,double resolution) {
        for (double step : new double[]{0.25,0.375,0.5,0.625,0.75,1.0}) {
            if(step<resolution)continue;
            List<Tile> result = raster(regions, yaw, step);
            if (!result.isEmpty() && result.size() <= MAX_TILES)
                return new Layout(List.copyOf(result), step);
        }
        throw new IllegalArgumentException("Deck too wide/complex for " + MAX_TILES + " collision entities");
    }

    private static List<Tile> raster(List<Region> regions, double yaw, double step) {
        List<Tile> topOnly=rasterLayer(regions,yaw,step);
        // A bench or cargo crate need not punch a hole in the floor below it.
        // Independent height layers often let us keep a much larger underlying
        // deck cube and overlay just the smaller raised piece. The union of
        // walkable tops is identical, but there are fewer tracked entities.
        Map<Double,List<Region>> layers=new LinkedHashMap<>();
        for(Region r:regions)layers.computeIfAbsent(r.height(),k->new ArrayList<>()).add(r);
        if(layers.size()==1)return topOnly;
        List<Tile> overlay=new ArrayList<>();
        for(List<Region> layer:layers.values()) {
            overlay.addAll(rasterLayer(layer,yaw,step));
            if(overlay.size()>=topOnly.size())return topOnly;
        }
        return overlay;
    }

    private static List<Tile> rasterLayer(List<Region> regions, double yaw, double step) {
        if (regions.isEmpty()) return List.of();
        double radians = Math.toRadians(yaw), cos = Math.cos(radians), sin = Math.sin(radians);
        double minX = Double.POSITIVE_INFINITY, minZ = minX, maxX = -minX, maxZ = -minX;
        for (Region region : regions) {
            for (double s : new double[]{region.minSide, region.maxSide})
                for (double f : new double[]{region.minForward, region.maxForward}) {
                    double x = -cos*s - sin*f, z = -sin*s + cos*f;
                    minX = Math.min(minX, x); maxX = Math.max(maxX, x);
                    minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
                }
        }
        int ix0 = (int)Math.floor(minX / step), iz0 = (int)Math.floor(minZ / step);
        int nx = (int)Math.ceil(maxX / step) - ix0, nz = (int)Math.ceil(maxZ / step) - iz0;
        if (nx <= 0 || nz <= 0 || (long)nx*nz > 160000L) return List.of();
        double[][] height = new double[nz][nx];
        boolean[][] used = new boolean[nz][nx];
        double margin = step * (Math.abs(cos) + Math.abs(sin)) / 2;
        for (int iz = 0; iz < nz; iz++) for (int ix = 0; ix < nx; ix++) {
            double wx = (ix0 + ix + 0.5)*step, wz = (iz0 + iz + 0.5)*step;
            double side = -cos*wx - sin*wz, forward = -sin*wx + cos*wz;
            double h = Double.NEGATIVE_INFINITY;
            for (Region r : regions) {
                if (r.height <= h || side < r.minSide - margin || side > r.maxSide + margin
                        || forward < r.minForward - margin || forward > r.maxForward + margin) continue;
                if (r.contains(side, forward)) {
                    h = r.height;
                } else if (r.width() < step || r.length() < step) {
                    // Very narrow rails/tips need some representation even
                    // when the cell centre does not land exactly on them.
                    int hits = 0;
                    for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) {
                        double dx = a*step*0.32, dz = b*step*0.32;
                        if (r.contains(side-cos*dx-sin*dz, forward-sin*dx+cos*dz)) hits++;
                    }
                    if (hits >= 3) h = r.height;
                }
            }
            height[iz][ix] = h;
        }
        List<Tile> result = new ArrayList<>();
        // Greedily cover equal-height samples with the largest cubes first.
        // Occupancy cells never overlap and never merge across elevation changes.
        int maxSquare = Math.min(8, (int)Math.floor(3.0 / step));
        for (int size = maxSquare; size >= 1; size--)
            for (int iz = 0; iz + size <= nz; iz++) for (int ix = 0; ix + size <= nx; ix++) {
                double h = height[iz][ix];
                if (h == Double.NEGATIVE_INFINITY || used[iz][ix]) continue;
                if (!fits(height, used, ix, iz, size, h)) continue;
                for (int z = iz; z < iz + size; z++)
                    Arrays.fill(used[z], ix, ix + size, true);
                result.add(new Tile((ix0 + ix + size/2.0)*step, (iz0 + iz + size/2.0)*step, h, size*step));
                if (result.size() > MAX_TILES) return result;
            }
        return result;
    }

    private static boolean fits(double[][] height, boolean[][] used, int ix, int iz, int size, double h) {
        for (int z = iz; z < iz + size; z++) for (int x = ix; x < ix + size; x++)
            if (used[z][x] || Math.abs(height[z][x] - h) > 1e-7) return false;
        return true;
    }

    static List<HullSample> hullSamples(List<Region> parts) {
        List<HullSample> result = new ArrayList<>();
        for (Region r : parts) {
            int ns = Math.max(1, (int)Math.ceil(r.width()/0.75));
            int nf = Math.max(1, (int)Math.ceil(r.length()/0.75));
            for (int s=0;s<=ns;s++) for (int f=0;f<=nf;f++) {
                // Slight inset prevents a zero-width mathematical edge from
                // rejecting a ship on the other side of a block boundary.
                double side = r.minSide + (r.width() * s / ns);
                double forward = r.minForward + (r.length() * f / nf);
                side = Math.max(r.minSide + 1e-4, Math.min(r.maxSide - 1e-4, side));
                forward = Math.max(r.minForward + 1e-4, Math.min(r.maxForward - 1e-4, forward));
                result.add(new HullSample(side, forward, r.height));
            }
            if (result.size() > 12000) throw new IllegalArgumentException("Hull is too large");
        }
        return List.copyOf(result);
    }
}
