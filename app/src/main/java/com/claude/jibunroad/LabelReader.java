package com.claude.jibunroad;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 우체국 송장에서 받는분 주소를 고른다. (순수 자바)
 * 보내는분 주소도 함께 인쇄되므로: 받는분 글자가 훨씬 크고, 보내는분 칸에만 오른쪽에 우편번호가 붙는 점을 이용한다.
 */
final class LabelReader {
    /** 글자 한 줄. (x,y)=글자 방향 기준 왼쪽 위, (rx,ry)=오른쪽 위, h=글자 높이 */
    static final class Line {
        final String text; final double x, y, rx, ry, h;
        Line(String text, double x, double y, double rx, double ry, double h) {
            this.text = text; this.x = x; this.y = y; this.rx = rx; this.ry = ry; this.h = h;
        }
        double len() { return Math.max(1, Math.hypot(rx - x, ry - y)); }
    }
    static final class Found {
        String address;     // 경기도 양평군 용문면 상광길 24-92
        String number;      // 24-92
        String detail = ""; // 101동 1203호
        boolean road;       // 도로명주소인지 (아니면 지번)
        boolean sure;       // 받는분 칸이라고 확신할 수 있는지
        double score;
    }

    static final String SIDO = "(?:서울|부산|대구|인천|광주|대전|울산|세종|경기|강원|충북|충남|전북|전남|경북|경남|제주|충청[북남]|전라[북남]|경상[북남])"
        + "(?:통합특별시|특별자치시|특별자치도|특별시|광역시|시|도)?|전남광주통합특별시";
    /** 도로명 안에서 줄이 바뀔 수 있어("광탄문화마을8 / 길 14") 공백을 허용한다 */
    private static final Pattern ROAD = Pattern.compile(
        "^(?:(" + SIDO + ")\\s*)?"
        + "((?:[가-힣]{1,4}?(?:시|군|구)\\s*){0,2})"
        + "(?:([가-힣]{1,5}?\\d?(?:읍|면))\\s*)?"
        + "([가-힣][가-힣A-Za-z0-9·.\\s]{0,18}?(?:로|길)(?:\\s?\\d{1,4}\\s?번?[가-하]?\\s?길)?)\\s*"
        + "(지하\\s*)?([1-9]\\d{0,4})(?:\\s?-\\s?([1-9]\\d{0,3}))?(?!\\d|\\s?가(?![가-힣]))");   // 을지로3가 302 는 지번
    private static final Pattern DONG_FIRST = Pattern.compile("[가-힣]{1,7}\\d{0,2}(?:동|리|\\d가)\\s+(.{2,})");
    private static final Pattern UNIT = Pattern.compile("(?:[0-9A-Za-z가-힣]{1,4}동\\s*)?\\d{1,4}\\s?호");

    static Found parse(String raw) {
        String t = clean(raw);
        Matcher m = ROAD.matcher(t);
        Found f = new Found();
        boolean road = m.find();
        String name = road ? m.group(4) : "";
        // "광탄리 상광길 24"는 도로명만, "광탄리 123 …길 4"는 지번으로 본다
        Matcher dong = DONG_FIRST.matcher(name);
        if (dong.matches()) {
            if (dong.group(1).matches("(?:산\\s*)?\\d.*")) road = false;
            else name = dong.group(1);
        }
        if (road) {
            String region = squeeze(join(m.group(1), m.group(2), m.group(3)));
            if (region.isEmpty()) return null;
            f.number = m.group(6) + (m.group(7) == null ? "" : "-" + m.group(7));
            f.address = region + " " + name.replaceAll("\\s", "") + " " + (m.group(5) == null ? "" : "지하 ") + f.number;
            f.detail = unit(t.substring(m.end()));
            f.road = true;
            return f;
        }
        for (JibunExtractor.Jibun j : JibunExtractor.extract(t)) {
            if (j.region.isEmpty() || !t.replaceAll("\\s", "").startsWith(j.region.replaceAll("\\s", ""))) continue;
            f.address = j.text();
            f.number = j.lot();
            Matcher lot = Pattern.compile("(?<!\\d)" + j.main + "(?!\\d)").matcher(t);
            if (lot.find()) f.detail = unit(t.substring(lot.end()).replaceFirst("^\\s?번지\\s?\\d{1,2}\\s?호|^\\s?-\\s?\\d+", ""));
            return f;
        }
        return null;
    }
    private static String unit(String rest) {
        Matcher u = UNIT.matcher(rest);
        return u.find() ? u.group().replaceAll("\\s+", " ") : "";
    }

    static Found read(List<Line> input) {
        List<Line> lines = mergeRows(input);
        if (lines.isEmpty()) return null;
        List<Double> hs = new ArrayList<>();
        for (Line l : lines) hs.add(l.h);
        Collections.sort(hs);
        double median = hs.get(hs.size() / 2);

        Found best = null;
        for (Line a : lines) {
            List<Line> below = following(a, lines);
            StringBuilder s = new StringBuilder(a.text);
            double tall = a.h;
            Found f = parse(s.toString());
            int used = 0;
            while (f == null && used < below.size()) {
                Line n = below.get(used++);
                s.append(' ').append(strip(n.text));
                tall = Math.max(tall, n.h);
                f = parse(s.toString());
            }
            if (f == null) continue;
            if (f.detail.isEmpty() && used < below.size() && below.get(used).h > tall * 0.7) f.detail = unit(below.get(used).text);
            boolean zip = zipOnRight(a, used, below, lines);
            f.sure = !zip && tall >= median * 1.35 && Pattern.compile("^(?:" + SIDO + ")").matcher(f.address).find();
            // 큰 글자 우선, 시·도부터 읽힌 것 우선, 우편번호가 붙은 칸(보내는분)은 뒤로
            f.score = tall * (zip ? 0.4 : 1) * (1 + 0.1 * f.address.split(" ").length);
            if (best == null || f.score > best.score) best = f;
        }
        return best;
    }

    /** a 바로 아래로 이어지는, 왼쪽이 나란한 줄들 */
    private static List<Line> following(Line a, List<Line> all) {
        double dx = (a.rx - a.x) / a.len(), dy = (a.ry - a.y) / a.len();
        List<double[]> pos = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            Line b = all.get(i);
            if (b == a || b.text.trim().length() < 2) continue;
            double u = (b.x - a.x) * dx + (b.y - a.y) * dy, v = -(b.x - a.x) * dy + (b.y - a.y) * dx;
            double big = Math.max(a.h, b.h);
            if (v > a.h * 0.5 && v < big * 5 && Math.abs(u) < big * 2.5) pos.add(new double[]{v, i});
        }
        Collections.sort(pos, (p, q) -> Double.compare(p[0], q[0]));
        List<Line> out = new ArrayList<>();
        for (double[] p : pos) if (out.size() < 3) out.add(all.get((int) p[1]));
        return out;
    }
    private static boolean zipOnRight(Line a, int used, List<Line> below, List<Line> all) {
        double dx = (a.rx - a.x) / a.len(), dy = (a.ry - a.y) / a.len();
        double bottom = a.h * 1.3;
        for (int i = 0; i < used; i++) {
            Line b = below.get(i);
            bottom = Math.max(bottom, -(b.x - a.x) * dy + (b.y - a.y) * dx + b.h * 0.7);
        }
        if (Pattern.compile("(?<![\\d-])\\d{5}$").matcher(a.text.trim()).find()) return true;
        for (Line z : all) {
            if (!z.text.trim().matches("\\(?\\d{5}\\)?")) continue;
            double u = (z.x - a.x) * dx + (z.y - a.y) * dy, v = -(z.x - a.x) * dy + (z.y - a.y) * dx;
            if (u > a.h * 3 && v > -a.h && v < bottom) return true;
        }
        return false;
    }
    /** 한 줄이 여러 조각으로 읽혔으면 잇는다 */
    private static List<Line> mergeRows(List<Line> in) {
        List<Line> l = new ArrayList<>();
        for (Line x : in) if (x.h > 0 && !x.text.trim().isEmpty()) l.add(x);
        for (boolean again = true; again; ) {
            again = false;
            outer:
            for (int i = 0; i < l.size(); i++) for (int k = 0; k < l.size(); k++) {
                if (i == k) continue;
                Line a = l.get(i), b = l.get(k);
                if (a.text.trim().length() < 2) continue;
                double dx = (a.rx - a.x) / a.len(), dy = (a.ry - a.y) / a.len();
                double u = (b.x - a.x) * dx + (b.y - a.y) * dy, v = -(b.x - a.x) * dy + (b.y - a.y) * dx;
                double r = b.h / a.h, gap = u - a.len();
                if (Math.abs(v) < a.h * 0.45 && gap > -a.h * 0.5 && gap < a.h * 1.3 && r > 0.6 && r < 1.67) {
                    l.set(i, new Line(a.text + " " + b.text, a.x, a.y, b.rx, b.ry, Math.max(a.h, b.h)));
                    l.remove(k);
                    again = true;
                    break outer;
                }
            }
        }
        return l;
    }

    /** 왼쪽에 세로로 인쇄된 "보낸분/받는분" 글자가 줄 앞에 붙어 읽힌 것을 뗀다 */
    static String strip(String s) {
        String t = s.trim().replaceFirst("^[보내낸분받는]{1,3}\\s+", "").replaceFirst("^[받는]+(?=[가-힣])", "");
        return t.replaceFirst("^[보내낸분](?=" + SIDO + ")", "").replaceFirst("^[보내낸분](?=[로길]\\s?\\d)", "");
    }
    private static String clean(String s) {
        return strip(JibunExtractor.normalize(s)).replaceAll("\\s+", " ").trim();
    }
    private static String join(String... p) {
        StringBuilder b = new StringBuilder();
        for (String x : p) if (x != null) b.append(x.trim()).append(' ');
        return b.toString();
    }
    private static String squeeze(String s) { return s.replaceAll("\\s+", " ").trim(); }
    private LabelReader() {}
}
