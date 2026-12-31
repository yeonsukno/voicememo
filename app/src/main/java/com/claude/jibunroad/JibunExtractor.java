package com.claude.jibunroad;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 인식된 글자에서 지번주소만 골라낸다. 안드로이드에 의존하지 않는 순수 자바. */
final class JibunExtractor {
    static final class Jibun {
        final String region;   // "서울 강남구 " 처럼 동/리 앞부분 (없으면 "")
        final String dong;     // 역삼동, 을지로3가, 고기리
        final boolean mountain;
        final int main, sub;

        Jibun(String region, String dong, boolean mountain, int main, int sub) {
            this.region = region; this.dong = dong; this.mountain = mountain;
            this.main = main; this.sub = sub;
        }
        String lot() { return (mountain ? "산 " : "") + main + (sub > 0 ? "-" + sub : ""); }
        String text() { return (region.isEmpty() ? "" : region + " ") + dong + " " + lot(); }
        /** 행정동(역삼1동)은 지번에 쓰이는 법정동(역삼동)으로 바꾼 검색어. 바꿀 게 없으면 null */
        String legalDongText() {
            String d = dong.replaceFirst("^([가-힣]+?)\\d{1,2}동$", "$1동");
            return d.equals(dong) ? null : new Jibun(region, d, mountain, main, sub).text();
        }
    }

    private static final String SIDO =
        "(?:서울|부산|대구|인천|광주|대전|울산|세종)(?:특별자치시|특별시|광역시|시)?"
        + "|(?:경기|강원|충청북|충청남|전라북|전라남|전북|경상북|경상남|제주)(?:특별자치도|도)"
        + "|경기|강원|충북|충남|전북|전남|경북|경남|제주";
    private static final String DONG =
        "[가-힣]{1,6}로\\s?\\d{1,2}\\s?가"
        + "|[가-힣]{1,7}?\\d{0,2}동\\s?\\d{1,2}\\s?가"
        + "|[가-힣]{1,4}\\d{1,2}\\s?가"
        + "|[가-힣]{1,7}?\\d{0,2}동"
        + "|[가-힣]{1,6}?\\d{0,2}리";
    private static final Pattern P = Pattern.compile(
        "(?<![가-힣])"
        + "(?:(" + SIDO + ")\\s*)?"
        + "((?:[가-힣]{1,4}?(?:시|군|구)\\s*){0,2})"
        + "(?:([가-힣]{1,5}?\\d?(?:읍|면))\\s*)?"
        + "(" + DONG + ")"
        + "(?:\\s*,)?\\s*"
        + "(산\\s*)?([1-9]\\d{0,3})(?!\\d)"
        + "(?:\\s?번지\\s?([1-9]\\d?)\\s?호(?!\\d)|\\s?-\\s?([1-9]\\d{0,3})(?!\\d)|\\s?번지)?"
        + "(?!\\s?(?:-\\s?\\d|[.,:/]\\d|동(?![가-힣])|층|원|년|월|일(?![가-힣])|명|개|세대|가구|%|㎡|m))");

    /** 앞에 시·군·구가 없을 때 동/리로 착각하기 쉬운 낱말 */
    private static final Set<String> NOT_DONG = new HashSet<>(Arrays.asList(
        "운동", "활동", "이동", "자동", "수동", "행동", "작동", "변동", "공동", "노동", "연동", "아동", "가동",
        "관리", "처리", "정리", "거리", "수리", "우리", "요리", "분리", "권리", "금리", "대리", "논리", "유리", "총리"));

    static String normalize(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c >= '！' && c <= '～') c -= 0xFEE0;             // 전각 → 반각
            if ("‐‑‒–—―−~ㅡ".indexOf(c) >= 0) c = '-';
            b.append(c == '\u00A0' || c == '\u3000' || c == '\t' ? ' ' : c);
        }
        String t = b.toString();
        // 숫자 사이에서 자주 틀리는 글자
        t = t.replaceAll("(?<=\\d)[oO](?=[\\d\\-\\s번]|$)", "0");
        t = t.replaceAll("(?<=[\\d\\-])[lI|](?=[\\d\\-\\s번]|$)", "1");
        t = t.replaceAll("(?<=[동리가]\\s)[lI|](?=[\\d\\-])", "1");
        return t;
    }

    static List<Jibun> extract(String raw) {
        String t = normalize(raw);
        List<Jibun> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        Matcher m = P.matcher(t);
        while (m.find()) {
            String region = join(m.group(1), split(m.group(2)), m.group(3));
            String dong = m.group(4).replaceAll("\\s", "");
            if (region.isEmpty() && NOT_DONG.contains(dong)) continue;
            // 시·군·구 없이 "역삼동 102호" 꼴이면 건물 호수일 수 있어 제외
            String sub = m.group(7) != null ? m.group(7) : m.group(8);
            boolean unit = t.substring(m.end()).matches("(?s)\\s?호.*");
            if (unit && sub == null) continue;
            Jibun j = new Jibun(region, dong, m.group(5) != null,
                Integer.parseInt(m.group(6)), sub == null ? 0 : Integer.parseInt(sub));
            if (seen.add(j.text())) out.add(j);
        }
        return out;
    }

    private static String split(String s) {
        return s == null ? "" : s.trim().replaceAll("\\s+", " ");
    }
    private static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p == null || p.trim().isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(p.trim());
        }
        return b.toString();
    }
    private JibunExtractor() {}
}
