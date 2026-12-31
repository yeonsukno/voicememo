package com.claude.jibunroad;

/** 주소 API가 주는 UTM-K(EPSG:5179) 좌표를 위도·경도로 바꾼다. */
final class Tm {
    static double[] toLatLon(double x, double y) {
        double a = 6378137, f = 1 / 298.257222101, k0 = 0.9996, lat0 = Math.toRadians(38), lon0 = Math.toRadians(127.5);
        double e2 = f * (2 - f), ep2 = e2 / (1 - e2);
        double m = arc(a, e2, lat0) + (y - 2000000) / k0;
        double mu = m / (a * (1 - e2 / 4 - 3 * e2 * e2 / 64 - 5 * e2 * e2 * e2 / 256));
        double e1 = (1 - Math.sqrt(1 - e2)) / (1 + Math.sqrt(1 - e2));
        double p = mu + (3 * e1 / 2 - 27 * Math.pow(e1, 3) / 32) * Math.sin(2 * mu)
            + (21 * e1 * e1 / 16 - 55 * Math.pow(e1, 4) / 32) * Math.sin(4 * mu)
            + 151 * Math.pow(e1, 3) / 96 * Math.sin(6 * mu);
        double s = Math.sin(p), c = Math.cos(p), t = Math.tan(p) * Math.tan(p), cc = ep2 * c * c;
        double n = a / Math.sqrt(1 - e2 * s * s), r = a * (1 - e2) / Math.pow(1 - e2 * s * s, 1.5);
        double d = (x - 1000000) / (n * k0);
        double lat = p - n * Math.tan(p) / r * (d * d / 2 - (5 + 3 * t + 10 * cc - 4 * cc * cc - 9 * ep2) * Math.pow(d, 4) / 24
            + (61 + 90 * t + 298 * cc + 45 * t * t - 252 * ep2 - 3 * cc * cc) * Math.pow(d, 6) / 720);
        double lon = lon0 + (d - (1 + 2 * t + cc) * Math.pow(d, 3) / 6
            + (5 - 2 * cc + 28 * t - 3 * cc * cc + 8 * ep2 + 24 * t * t) * Math.pow(d, 5) / 120) / c;
        return new double[]{Math.toDegrees(lat), Math.toDegrees(lon)};
    }
    private static double arc(double a, double e2, double p) {
        double e4 = e2 * e2, e6 = e4 * e2;
        return a * ((1 - e2 / 4 - 3 * e4 / 64 - 5 * e6 / 256) * p - (3 * e2 / 8 + 3 * e4 / 32 + 45 * e6 / 1024) * Math.sin(2 * p)
            + (15 * e4 / 256 + 45 * e6 / 1024) * Math.sin(4 * p) - 35 * e6 / 3072 * Math.sin(6 * p));
    }
    private Tm() {}
}
