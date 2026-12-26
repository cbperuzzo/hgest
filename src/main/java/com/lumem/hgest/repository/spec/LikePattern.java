package com.lumem.hgest.repository.spec;

final class LikePattern {

    static final char ESCAPE = '\\';

    private LikePattern() { }

    static String contains(String text) {
        return "%" + text.toLowerCase().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
