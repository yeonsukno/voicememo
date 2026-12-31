package com.claude.jibunroad;

/** 직선거리로 짧은 방문 순서를 찾는다. (순수 자바, 폰 안에서 계산) */
final class Route {
    /** pts[0]은 출발지. back이면 마지막에 출발지로 돌아오는 거리까지 줄인다. 방문 순서(0으로 시작)를 돌려준다 */
    static int[] order(double[][] pts, boolean back) {
        int n = pts.length;
        long end = System.nanoTime() + 3_000_000_000L;   // 많아도 3초쯤에서 멈춘다
        double[][] d = new double[n][n];
        for (int i = 0; i < n; i++) for (int k = 0; k < n; k++) d[i][k] = meters(pts[i], pts[k]);
        int[] best = null;
        double bestLen = Double.MAX_VALUE;
        // 첫 배송지를 바꿔 가며 여러 번 시작해 가장 짧은 것을 고른다
        for (int s = 0; s < Math.min(Math.max(n - 1, 1), 12); s++) {
            int[] p = greedy(d, n, s);
            improve(p, d, back, end);
            double len = length(p, d, back);
            if (len < bestLen - 1e-6) { bestLen = len; best = p; }
            if (System.nanoTime() > end) break;
        }
        return best;
    }
    private static int[] greedy(double[][] d, int n, int skip) {
        int[] p = new int[n];
        boolean[] used = new boolean[n];
        used[0] = true;
        for (int i = 1; i < n; i++) {
            int pick = -1;
            for (int rank = i == 1 ? skip : 0; rank >= 0; rank--) {   // 첫 곳만 skip번째로 가까운 곳
                int near = -1;
                for (int k = 1; k < n; k++) if (!used[k] && (near < 0 || d[p[i - 1]][k] < d[p[i - 1]][near])) near = k;
                if (near < 0) break;
                if (pick >= 0) used[pick] = true;
                pick = near;
                used[pick] = true;
            }
            if (i == 1) { java.util.Arrays.fill(used, false); used[0] = true; used[pick] = true; }
            p[i] = pick;
        }
        return p;
    }
    /** 구간 뒤집기(2-opt)와 1~3곳 옮기기(or-opt)를 더 줄지 않을 때까지 되풀이한다 */
    private static void improve(int[] p, double[][] d, boolean back, long end) {
        int n = p.length;
        for (int round = 0; round < 200; round++) {
            boolean better = false;
            for (int i = 1; i < n - 1; i++) for (int k = i + 1; k < n; k++) {
                int a = p[i - 1], b = p[i], c = p[k], e = k + 1 < n ? p[k + 1] : back ? p[0] : -1;
                double gain = d[a][b] - d[a][c] + (e < 0 ? 0 : d[c][e] - d[b][e]);
                if (gain > 1e-6) {
                    for (int x = i, y = k; x < y; x++, y--) { int t = p[x]; p[x] = p[y]; p[y] = t; }
                    better = true;
                }
            }
            for (int size = 1; size <= 3; size++) for (int i = 1; i + size <= n; i++) {
                if (System.nanoTime() > end) return;
                double base = length(p, d, back), top = base - 1e-6;
                int[] win = null;
                for (int to = 1; to + size <= n; to++) {
                    if (to == i) continue;
                    int[] q = move(p, i, size, to);
                    double len = length(q, d, back);
                    if (len < top) { top = len; win = q; }
                }
                if (win != null) { System.arraycopy(win, 0, p, 0, n); better = true; }
            }
            if (!better) return;
        }
    }
    private static int[] move(int[] p, int from, int size, int to) {
        int[] rest = new int[p.length - size], q = new int[p.length];
        System.arraycopy(p, 0, rest, 0, from);
        System.arraycopy(p, from + size, rest, from, p.length - from - size);
        System.arraycopy(rest, 0, q, 0, to);
        System.arraycopy(p, from, q, to, size);
        System.arraycopy(rest, to, q, to + size, rest.length - to);
        return q;
    }
    static double length(int[] p, double[][] d, boolean back) {
        double s = 0;
        for (int i = 1; i < p.length; i++) s += d[p[i - 1]][p[i]];
        return back ? s + d[p[p.length - 1]][p[0]] : s;
    }
    static double meters(double[] a, double[] b) {
        double y = Math.toRadians(b[0] - a[0]), x = Math.toRadians(b[1] - a[1]) * Math.cos(Math.toRadians((a[0] + b[0]) / 2));
        return 6371000 * Math.hypot(x, y);
    }
    private Route() {}
}
