package com.beibei.voice;

final class ServerAddress {
    static final String DEFAULT = "https://ly-ly-voice.vercel.app";

    private ServerAddress() {}

    static boolean isValidHttpsBase(String value) {
        try {
            java.net.URI uri = new java.net.URI(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
                    && uri.getRawUserInfo() == null && uri.getRawQuery() == null
                    && uri.getRawFragment() == null;
        } catch (java.net.URISyntaxException | NullPointerException e) {
            return false;
        }
    }

    static String resolve(String saved) {
        String value = saved == null ? "" : saved.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        return value.isEmpty() ? DEFAULT : value;
    }
}
