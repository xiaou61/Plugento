package io.github.xiaou61.plugento.common.util;

public final class Texts {

    private Texts() {}

    public static String truncate(String value, int max) {
        if (value == null || max <= 0) {
            return "";
        }
        if (value.length() <= max) {
            return value;
        }
        int end = max;
        if (Character.isHighSurrogate(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(0, end);
    }
}
