package io.github.lengsukq.opaldesk.net;

/** Destination ports only. Zero is never a connection target. */
public final class CastPort {
    public static final int DEFAULT = 19878;

    private CastPort() {}

    public static final class Endpoint {
        public final String host;
        public final int port;

        private Endpoint(String host, int port) {
            this.host = host;
            this.port = port;
        }
    }

    /** Manual input on both Android clients. Never resolve a name on the UI thread. */
    public static Endpoint parseEndpoint(String input, int defaultPort) {
        if (input == null || defaultPort < 1 || defaultPort > 65535) return null;
        String text = input.trim();
        if (text.isEmpty()) return null;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch) || Character.isSpaceChar(ch)
                    || Character.isISOControl(ch) || "/\\?#@".indexOf(ch) >= 0) return null;
        }
        String host = text;
        int port = defaultPort;
        int split = -1;
        if (text.startsWith("[")) {
            int end = text.indexOf(']');
            if (end <= 1) return null;
            host = text.substring(1, end);
            if (host.indexOf(':') < 0) return null;
            if (end + 1 < text.length()) {
                if (text.charAt(end + 1) != ':') return null;
                split = end + 1;
            }
        } else if (text.indexOf(':') == text.lastIndexOf(':')) {
            split = text.indexOf(':');
            if (split >= 0) host = text.substring(0, split);
        }
        if (host.isEmpty() || host.indexOf('[') >= 0 || host.indexOf(']') >= 0) return null;
        if (split >= 0) {
            Integer explicit = parse(text.substring(split + 1));
            if (explicit == null) return null;
            port = explicit;
        }
        return new Endpoint(host, port);
    }

    public static Integer parse(String value) {
        if (value == null) return DEFAULT;
        if (value.isEmpty()) return null;
        int port = 0;
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch < '0' || ch > '9') return null;
            port = port * 10 + (ch - '0');
            if (port > 65535) return null;
        }
        return port == 0 ? null : port;
    }
}
