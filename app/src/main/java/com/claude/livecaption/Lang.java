package com.claude.livecaption;

/** 인식할 언어와 그 음성인식 모델. */
enum Lang {
    EN("영어", "en", "vosk-model-small-en-us-0.15", 40, true),
    EN_BIG("영어 (더 정확함)", "en", "vosk-model-en-us-0.22-lgraph", 128, true),
    JA("일본어", "ja", "vosk-model-small-ja-0.22", 48, false),
    ZH("중국어", "zh", "vosk-model-small-cn-0.22", 42, false),
    ES("스페인어", "es", "vosk-model-small-es-0.42", 39, true),
    FR("프랑스어", "fr", "vosk-model-small-fr-0.22", 41, true),
    DE("독일어", "de", "vosk-model-small-de-0.15", 45, true),
    RU("러시아어", "ru", "vosk-model-small-ru-0.22", 45, true),
    VI("베트남어", "vi", "vosk-model-small-vn-0.4", 32, true);

    final String label, code, model;
    final int mb;
    final boolean spaced;

    Lang(String label, String code, String model, int mb, boolean spaced) {
        this.label = label; this.code = code; this.model = model; this.mb = mb; this.spaced = spaced;
    }

    String url() { return "https://alphacephei.com/vosk/models/" + model + ".zip"; }

    /** 일본어·중국어 인식 결과는 단어마다 띄어져 나오므로 붙인다. */
    String clean(String s) { return spaced ? s.trim() : s.replace(" ", ""); }

    static Lang of(String name) {
        for (Lang l : values()) if (l.name().equals(name)) return l;
        return EN;
    }
}
