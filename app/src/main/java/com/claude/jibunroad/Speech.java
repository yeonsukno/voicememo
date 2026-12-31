package com.claude.jibunroad;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 말로 한 주소를 글자 주소로 바꾼다. "상광길 이십사 다시 구십이" → "상광길 24-92" (순수 자바) */
final class Speech {
    private static final String NUM = "영공일이삼사오육륙칠팔구십백천";
    private static final Pattern WORD = Pattern.compile("([" + NUM + "]+)(번지|번길|번|호|동|층)?");
    private static final Pattern REGION = Pattern.compile("^(?:(?:" + LabelReader.SIDO + ")\\s)?(?:[가-힣]{1,4}(?:시|군|구)\\s){1,2}|^세종\\S*\\s");

    static String normalize(String said) {
        String t = said.replaceAll("[.,]", " ").replaceAll("\\s+", " ").trim();
        // 붙여 들린 것 떼기: 상광길이십사다시구십이
        t = t.replaceAll("(?<=[" + NUM + "\\d])\\s*(?:번지)?\\s*(?:다시|대시|데시|빼기)\\s*(?=[" + NUM + "\\d])", " 다시 ");
        t = t.replaceAll("(?<=[가-힣](?:로|길|동|리|가))(?=[" + NUM + "]{2,}(?:번지|번길|호|\\s|$))", " ");
        t = t.replaceAll("(?<=\\s산)(?=[" + NUM + "]{2,}(?:번지|\\s|$))", " ");
        List<String> out = new ArrayList<>();
        String[] w = t.split(" ");
        boolean number = false;                       // 바로 앞이 숫자였는지
        for (int i = 0; i < w.length; i++) {
            String prev = out.isEmpty() ? "" : out.get(out.size() - 1);
            boolean place = number || prev.equals("다시") || prev.equals("산") || prev.equals("번지") || prev.matches("[가-힣].*(?:로|길|동|리|가)|.*\\d(?:번지|동|가)");
            StringBuilder run = new StringBuilder();
            int k = i;
            // "이십 사"처럼 띄어 들린 숫자는 한 숫자로 본다
            while (place && k < w.length && w[k].matches("[" + NUM + "]+") && joins(run, w[k])) run.append(w[k++]);
            String unit = "";
            if (place && k < w.length) {
                Matcher m = WORD.matcher(w[k]);
                if (m.matches() && m.group(2) != null && joins(run, m.group(1))) { run.append(m.group(1)); unit = m.group(2); k++; }
            }
            if (run.length() > 0) {
                out.add(value(run.toString()) + unit);
                i = k - 1;
                number = true;
            } else {
                out.add(w[i]);
                number = w[i].matches("\\d+(?:-\\d+)?(?:번지|동|호)?");
            }
        }
        t = String.join(" ", out);
        t = t.replaceAll("(\\d+)\\s*(?:번지)?\\s*(?:다시|대시|데시|빼기|에|의)\\s*(\\d+)", "$1-$2");
        return t.replaceAll("(\\d)\\s+(번지|번길|호)", "$1$2");
    }
    /** "칠백"+"육십"은 한 숫자, "백오십이"+"백일"은 다른 숫자 */
    private static boolean joins(CharSequence a, String b) {
        if (a.length() == 0) return true;
        int last = unit(a.charAt(a.length() - 1)), big = 1;
        for (char c : b.toCharArray()) big = Math.max(big, unit(c));
        if (last > 1) return big < last;
        return big == 1 && !a.toString().matches(".*[십백천].*");
    }
    private static int unit(char c) { return c == '십' ? 10 : c == '백' ? 100 : c == '천' ? 1000 : 1; }
    static int value(String s) {
        if (!s.matches(".*[십백천].*")) {             // 일공일 → 101
            int n = 0;
            for (char c : s.toCharArray()) n = Math.min(99999, n * 10 + digit(c));
            return n;
        }
        int sum = 0, d = 0;
        for (char c : s.toCharArray()) {
            int u = unit(c);
            if (u == 1) d = digit(c);
            else { sum += Math.max(1, d) * u; d = 0; }
        }
        return sum + d;
    }
    private static int digit(char c) { return c == '공' ? 0 : c == '륙' ? 6 : "영일이삼사오육칠팔구".indexOf(c); }

    /** 시·군을 빼고 말했으면 평소 배송 지역을 앞에 붙인다. 못 알아들으면 null */
    static LabelReader.Found parse(String said, String region) {
        String t = normalize(said);
        LabelReader.Found f = LabelReader.parse(t);
        if (f != null && !f.address.matches("\\S+(?:읍|면) .*")) return f;
        LabelReader.Found g = region.isEmpty() ? null : LabelReader.parse(region + " " + t);
        return g != null ? g : f;
    }
    /** "경기도 양평군 용문면 …" → "경기도 양평군" */
    static String regionOf(String address) {
        Matcher m = REGION.matcher(address);
        return m.find() ? m.group().trim() : "";
    }
    static String clean(String region) { return region.trim().replaceAll("\\s+", " "); }
    private Speech() {}
}
