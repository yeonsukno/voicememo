package com.claude.jibunroad;

import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.util.MapTileIndex;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/** 국토교통부 브이월드 위성사진과, 그 위에 겹치는 도로·지명 */
final class Vworld {
    static final String SITE = "https://www.vworld.kr/";
    static String satellite = "https://api.vworld.kr/req/wmts/1.0.0/{key}/Satellite/{z}/{y}/{x}.jpeg";
    static String hybrid = "https://api.vworld.kr/req/wmts/1.0.0/{key}/Hybrid/{z}/{y}/{x}.png";

    static OnlineTileSourceBase source(String name, String template, String key) {
        return new OnlineTileSourceBase(name, 6, 19, 256, "", new String[]{""}, "공간정보 브이월드(국토교통부)") {
            @Override public String getTileURLString(long i) {
                return url(template, key, MapTileIndex.getZoom(i), MapTileIndex.getX(i), MapTileIndex.getY(i));
            }
        };
    }
    private static String url(String template, String key, int z, int x, int y) {
        return template.replace("{key}", key).replace("{z}", "" + z).replace("{y}", "" + y).replace("{x}", "" + x);
    }
    /** 인증키가 되는지 사진 한 장을 받아 본다. 연결이 안 되면 IOException */
    static boolean works(String key) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url(satellite, key, 8, 218, 99)).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        try {
            String type = c.getContentType();
            int code = c.getResponseCode();
            if (code >= 500) throw new IOException("HTTP " + code);
            return code == 200 && type != null && type.startsWith("image/");
        } finally { c.disconnect(); }
    }
    private Vworld() {}
}
