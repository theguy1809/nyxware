package xyz.nyxware.module.player;

import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.util.MathHelper;

/** Placement position search used by the Rise Telly scaffold mode. */
public final class RiseScaffoldSearch {
    private static final int[][] NEIGHBORS = new int[][]{{-1, 0, 0}, {1, 0, 0}, {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}};
    private static final int[][] OFFSETS;

    private RiseScaffoldSearch() {
    }

    public static Candidate find(View view, double x, double y, double z, double offsetX, double offsetY, double offsetZ, Integer level) {
        double best = Double.POSITIVE_INFINITY;
        long bestOrder = Long.MAX_VALUE;
        int bx = 0;
        int by = 0;
        int bz = 0;
        boolean found = false;
        double tx = x + offsetX;
        double tz = z + offsetZ;
        for (int[] offset : OFFSETS) {
            double px = x + (double) offset[0];
            double py = y + (double) offset[1];
            double pz = z + (double) offset[2];
            if (level != null && Math.floor(py + 1.0) != (double) level.intValue()) {
                continue;
            }
            int ix = MathHelper.func_76128_c(px);
            int iy = MathHelper.func_76128_c(py);
            double dx = (double) ix + 0.5 - tx;
            double dy = y - 1.0 + offsetY - py;
            int iz = MathHelper.func_76128_c(pz);
            double dz = (double) iz + 0.5 - tz;
            double score = MathHelper.func_76133_a(dx * dx + dy * dy + dz * dz);
            if (score > best || view.block(ix, iy, iz) != 0) {
                continue;
            }
            long order = Long.MAX_VALUE;
            for (int n = 0; n < NEIGHBORS.length; ++n) {
                int[] side = NEIGHBORS[n];
                int sx = offset[0] - side[0];
                int sy = offset[1] - side[1];
                int sz = offset[2] - side[2];
                if (sx < -5 || sx > 5 || sy < -5 || sy > 5 || sz < -5 || sz > 5
                        || view.block(MathHelper.func_76128_c(x + (double) sx), MathHelper.func_76128_c(y + (double) sy),
                        MathHelper.func_76128_c(z + (double) sz)) != 1) {
                    continue;
                }
                long rank = ((((long) sx + 5L) * 11L + (long) sy + 5L) * 11L + (long) sz + 5L) * 6L + (long) n;
                order = Math.min(order, rank);
            }
            if (order == Long.MAX_VALUE || score == best && order >= bestOrder) {
                continue;
            }
            found = true;
            best = score;
            bestOrder = order;
            bx = offset[0];
            by = offset[1];
            bz = offset[2];
        }
        return found ? new Candidate(MathHelper.func_76128_c(x + (double) bx), MathHelper.func_76128_c(y + (double) by),
                MathHelper.func_76128_c(z + (double) bz), bx, by, bz) : null;
    }

    static {
        ArrayList<int[]> offsets = new ArrayList<int[]>();
        for (int x = -5; x <= 5; ++x) {
            for (int y = -5; y <= 5; ++y) {
                for (int z = -5; z <= 5; ++z) {
                    if (x * x + y * y + z * z > 25) {
                        continue;
                    }
                    offsets.add(new int[]{x, y, z});
                }
            }
        }
        offsets.sort(Comparator.comparingInt(value -> value[0] * value[0] + (value[1] + 1) * (value[1] + 1) + value[2] * value[2]));
        OFFSETS = offsets.toArray(new int[offsets.size()][]);
    }

    public interface View {
        int block(int x, int y, int z);
    }

    public static final class Candidate {
        private final int x;
        private final int y;
        private final int z;
        private final int dx;
        private final int dy;
        private final int dz;

        public Candidate(int x, int y, int z, int dx, int dy, int dz) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.dx = dx;
            this.dy = dy;
            this.dz = dz;
        }

        public int x() {
            return this.x;
        }

        public int y() {
            return this.y;
        }

        public int z() {
            return this.z;
        }

        public int dx() {
            return this.dx;
        }

        public int dy() {
            return this.dy;
        }

        public int dz() {
            return this.dz;
        }
    }
}
