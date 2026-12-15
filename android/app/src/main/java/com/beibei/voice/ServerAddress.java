package com.beibei.voice;

final class ServerAddress {
    static final String DEFAULT = "https://ly-ly-voice.vercel.app";

    private ServerAddress() {}

    static String resolve(String saved) {
        String value = saved == null ? "" : saved.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value.isEmpty() ? DEFAULT : value;
    }
}
