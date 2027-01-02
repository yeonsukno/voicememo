package com.claude.livecaption;

/** 소리를 받아 한국어 글로 내놓는 통역 방식. feed()와 close()는 한 스레드에서만 부른다. */
interface Engine {
    interface Listener { void onText(String source, String korean, boolean done); }
    void feed(short[] pcm, int n);
    void close();
}
