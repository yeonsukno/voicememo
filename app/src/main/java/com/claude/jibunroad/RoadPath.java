package com.claude.jibunroad;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 도로를 따라가는 경로 하나. 지금 위치가 경로의 어디쯤인지 계산한다. (순수 자바) */
final class RoadPath {
    final double[][] pts;
    final double[] along;       // 출발점부터 각 점까지의 거리(m)
    final double seconds;
    int seg;                    // 지금 지나는 구간
    double off, done;           // 경로에서 벗어난 거리, 지나온 거리 (m)
    double la, lo;              // 경로 위의 지금 위치

    RoadPath(double[][] pts, double seconds) {
        this.pts = pts;
        this.seconds = seconds;
        along = new double[pts.length];
        for (int i = 1; i < pts.length; i++) along[i] = along[i - 1] + Route.meters(pts[i - 1], pts[i]);
        la = pts[0][0];
        lo = pts[0][1];
    }
    static RoadPath parse(String body) throws Exception {
        JSONObject o = new JSONObject(body);
        if (!"Ok".equals(o.optString("code"))) return null;
        JSONObject r = o.getJSONArray("routes").getJSONObject(0);
        double[][] p = decode(r.getString("geometry"));
        return p.length < 2 ? null : new RoadPath(p, r.getDouble("duration"));
    }
    /** 구글 폴리라인(소수 5자리) */
    static double[][] decode(String s) {
        List<double[]> out = new ArrayList<>();
        int i = 0;
        long a = 0, b = 0;
        while (i < s.length()) {
            long[] d = new long[2];
            for (int k = 0; k < 2; k++) {
                int shift = 0, c;
                long v = 0;
                do { c = s.charAt(i++) - 63; v |= (long) (c & 31) << shift; shift += 5; } while (c >= 32 && i < s.length());
                d[k] = (v & 1) != 0 ? ~(v >> 1) : v >> 1;
            }
            a += d[0];
            b += d[1];
            out.add(new double[]{a / 1e5, b / 1e5});
        }
        return out.toArray(new double[0][]);
    }
    double length() { return along[along.length - 1]; }
    double left() { return Math.max(0, length() - done); }
    double leftSeconds() { return length() < 1 ? 0 : seconds * left() / length(); }

    /** 지금 위치를 경로 위에 맞춘다. 같은 길을 두 번 지나도 뒤로 튀지 않게 바로 앞쪽부터 찾는다 */
    void locate(double lat, double lon) {
        double[] near = scan(lat, lon, seg, done + 400);
        if (near[0] > 40) {
            double[] any = scan(lat, lon, 0, Double.MAX_VALUE);
            if (any[0] < near[0] - 15) near = any;
        }
        off = near[0];
        seg = (int) near[1];
        la = near[2];
        lo = near[3];
        done = along[seg] + Route.meters(pts[seg], new double[]{la, lo});
    }
    private double[] scan(double lat, double lon, int from, double until) {
        double k = Math.cos(Math.toRadians(lat));
        double[] best = {Double.MAX_VALUE, from, pts[from][0], pts[from][1]};
        for (int i = from; i < pts.length - 1 && (i == from || along[i] < until); i++) {
            double ax = (pts[i][1] - lon) * k, ay = pts[i][0] - lat, dx = (pts[i + 1][1] - pts[i][1]) * k, dy = pts[i + 1][0] - pts[i][0];
            double len = dx * dx + dy * dy, t = len == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len));
            double y = pts[i][0] + (pts[i + 1][0] - pts[i][0]) * t, x = pts[i][1] + (pts[i + 1][1] - pts[i][1]) * t;
            double d = Route.meters(new double[]{lat, lon}, new double[]{y, x});
            if (d < best[0]) best = new double[]{d, i, y, x};
        }
        return best;
    }
    /** 지금부터 m미터 앞의 점 */
    double[] ahead(double m) {
        double at = done + m;
        for (int i = seg; i < pts.length - 1; i++) if (along[i + 1] >= at) {
            double t = along[i + 1] == along[i] ? 0 : (at - along[i]) / (along[i + 1] - along[i]);
            return new double[]{pts[i][0] + (pts[i + 1][0] - pts[i][0]) * t, pts[i][1] + (pts[i + 1][1] - pts[i][1]) * t};
        }
        return pts[pts.length - 1];
    }
}
