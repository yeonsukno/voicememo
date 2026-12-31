package com.claude.jibunroad;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

/** 행정안전부 도로명주소 검색 API */
final class JusoApi {
    static final class Addr {
        String road, zip, jibun, building;
        String admCd, rnMgtSn, udrtYn, roadName;
        int buildMain, buildSub;
        String related;
        boolean mountain;
        int main, sub;

        boolean sameLot(JibunExtractor.Jibun j) {
            String legal = j.dong.replaceFirst("\\d{1,2}동$", "동");
            String all = jibun + " " + related;
            if (!all.contains(j.dong) && !all.contains(legal)) return false;
            if (mountain == j.mountain && main == j.main && sub == j.sub) return true;
            // 한 건물이 여러 필지에 걸쳐 있으면 관련지번으로 나온다
            for (String r : related.split(",")) {
                String[] w = r.trim().split("\\s+");
                String lot = w[w.length - 1].replace("번지", "");
                boolean san = lot.startsWith("산") || (w.length > 1 && w[w.length - 2].equals("산"));
                if (lot.replace("산", "").equals(j.lot().replace("산 ", "")) && san == j.mountain) return true;
            }
            return false;
        }
    }
    static final class Result {
        final List<Addr> list = new ArrayList<>();
        boolean exact;
        int total;
    }
    static final class ApiException extends Exception {
        final boolean badKey;
        ApiException(String msg, boolean badKey) { super(msg); this.badKey = badKey; }
    }

    static Result lookup(String key, String query) throws Exception {
        List<JibunExtractor.Jibun> parsed = JibunExtractor.extract(query);
        if (parsed.isEmpty()) return search(key, query, false);
        JibunExtractor.Jibun j = parsed.get(0);
        Result near = null;
        String legal = j.legalDongText();
        String[] words = legal == null ? new String[]{j.text()} : new String[]{j.text(), legal};
        for (boolean history : new boolean[]{false, true}) {
            for (String w : words) {
                Result r = search(key, w, history);
                Result hit = new Result();
                for (Addr a : r.list) if (a.sameLot(j)) hit.list.add(a);
                if (!hit.list.isEmpty()) {
                    hit.exact = true;
                    hit.total = r.total;
                    return hit;
                }
                if (near == null && !r.list.isEmpty()) near = r;
            }
        }
        return near == null ? new Result() : near;
    }

    /** 도로명주소로 찾아 도로명과 건물번호가 똑같은 것만 남긴다 */
    static List<Addr> road(String key, String address) throws Exception {
        String[] w = address.trim().split(" ");
        String num = w[w.length - 1];
        String name = w.length > 1 ? w[w.length - 2] : "";
        if (name.equals("지하") && w.length > 2) name = w[w.length - 3];
        List<Addr> out = new ArrayList<>();
        for (Addr a : search(key, address, false).list)
            if (a.roadName.equals(name) && num.equals(a.buildMain + (a.buildSub > 0 ? "-" + a.buildSub : ""))) out.add(a);
        return out;
    }
    /** 건물 출입구의 위도·경도. 없으면 null */
    static double[] coord(String key, Addr a) throws Exception {
        String url = "https://business.juso.go.kr/addrlink/addrCoordApi.do?resultType=json"
            + "&confmKey=" + URLEncoder.encode(key, "UTF-8") + "&admCd=" + a.admCd + "&rnMgtSn=" + a.rnMgtSn
            + "&udrtYn=" + a.udrtYn + "&buldMnnm=" + a.buildMain + "&buldSlno=" + a.buildSub;
        return parseCoord(get(url));
    }
    static double[] parseCoord(String body) throws Exception {
        JSONObject results = new JSONObject(body).getJSONObject("results");
        check(results.getJSONObject("common"));
        JSONArray l = results.optJSONArray("juso");
        if (l == null || l.length() == 0) return null;
        double x = l.getJSONObject(0).optDouble("entX", 0), y = l.getJSONObject(0).optDouble("entY", 0);
        return x > 0 && y > 0 ? Tm.toLatLon(x, y) : null;
    }

    private static Result search(String key, String word, boolean history) throws Exception {
        String clean = word.replaceAll("[%=<>\\[\\]]", " ").trim();
        String url = "https://business.juso.go.kr/addrlink/addrLinkApi.do?currentPage=1&countPerPage=30"
            + "&resultType=json&addInfoYn=Y&hstryYn=" + (history ? "Y" : "N")
            + "&confmKey=" + URLEncoder.encode(key, "UTF-8")
            + "&keyword=" + URLEncoder.encode(clean, "UTF-8");
        return parse(get(url));
    }

    static Result parse(String body) throws Exception {
        JSONObject results = new JSONObject(body).getJSONObject("results");
        JSONObject common = results.getJSONObject("common");
        check(common);
        Result r = new Result();
        r.total = common.optInt("totalCount");
        JSONArray a = results.optJSONArray("juso");
        for (int i = 0; a != null && i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            Addr x = new Addr();
            x.road = o.optString("roadAddr").trim();
            x.zip = o.optString("zipNo");
            x.jibun = o.optString("jibunAddr").trim();
            x.building = o.optString("bdNm").trim();
            x.related = o.isNull("relJibun") ? "" : o.optString("relJibun");
            x.mountain = "1".equals(o.optString("mtYn"));
            x.main = o.optInt("lnbrMnnm");
            x.sub = o.optInt("lnbrSlno");
            x.admCd = o.optString("admCd");
            x.rnMgtSn = o.optString("rnMgtSn");
            x.udrtYn = o.optString("udrtYn", "0");
            x.roadName = o.optString("rn");
            x.buildMain = o.optInt("buldMnnm");
            x.buildSub = o.optInt("buldSlno");
            boolean dup = false;
            for (Addr y : r.list) dup |= y.road.equals(x.road);
            if (!dup && !x.road.isEmpty()) r.list.add(x);
        }
        return r;
    }

    private static void check(JSONObject common) throws ApiException {
        String code = common.optString("errorCode");
        if ("0".equals(code)) return;
        boolean badKey = "E0001".equals(code) || "E0014".equals(code);
        throw new ApiException(common.optString("errorMessage", "주소 서버 오류") + " (" + code + ")", badKey);
    }

    private static String get(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        try {
            if (c.getResponseCode() != 200) throw new IOException("HTTP " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                return b.toString("UTF-8");
            }
        } finally { c.disconnect(); }
    }
    private JusoApi() {}
}
