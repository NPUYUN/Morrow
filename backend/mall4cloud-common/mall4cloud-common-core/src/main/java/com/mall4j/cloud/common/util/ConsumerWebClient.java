package com.mall4j.cloud.common.util;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Locale;
import java.util.regex.Pattern;

/** Coarse browser hints for consumer analytics only. Never use these fields to authorize a request. */
public record ConsumerWebClient(String channel, String peerIp, String deviceFamily, String browser) {
    private static final Pattern BROWSER = Pattern.compile(
            "\\b(edg(?:a|ios)?|fxios|firefox|crios|chrome|version)/(\\d{1,4})\\b");

    public static ConsumerWebClient from(HttpServletRequest request) {
        if (request == null) return new ConsumerWebClient("UNKNOWN", "", "UNKNOWN", "UNKNOWN");
        String agent = request.getHeader("User-Agent");
        String ua = agent == null ? "" : agent.toLowerCase(Locale.ROOT);
        String family = family(ua);
        String channel;
        if ("?1".equals(request.getHeader("Sec-CH-UA-Mobile")) || ua.contains("mobile")
                || family.equals("ANDROID") || family.equals("IOS")) {
            channel = "MOBILE";
        } else if (!family.equals("UNKNOWN") || "?0".equals(request.getHeader("Sec-CH-UA-Mobile"))) {
            channel = "PC";
        } else {
            channel = "UNKNOWN";
        }
        // Only the observed transport peer is recorded. Arbitrary forwarded chains are not trustworthy.
        String peer = request.getRemoteAddr();
        if (peer == null || !peer.matches("[0-9a-fA-F:.]{1,45}")) peer = "";
        return new ConsumerWebClient(channel, peer, family, browser(ua));
    }

    private static String family(String ua) {
        if (ua.contains("iphone") || ua.contains("ipad") || ua.contains("ipod")) return "IOS";
        if (ua.contains("android")) return "ANDROID";
        if (ua.contains("windows nt")) return "WINDOWS";
        if (ua.contains("macintosh")) return "MACOS";
        if (ua.contains("cros ")) return "CHROMEOS";
        if (ua.contains("x11") && ua.contains("linux")) return "LINUX";
        return "UNKNOWN";
    }

    private static String browser(String ua) {
        var matcher = BROWSER.matcher(ua);
        String browser = "UNKNOWN";
        while (matcher.find()) {
            String product = matcher.group(1);
            if (product.startsWith("edg")) return "EDGE/" + matcher.group(2);
            if (product.equals("firefox") || product.equals("fxios")) return "FIREFOX/" + matcher.group(2);
            if (product.equals("chrome") || product.equals("crios")) browser = "CHROME/" + matcher.group(2);
            if (product.equals("version") && ua.contains("safari/") && browser.equals("UNKNOWN")) {
                browser = "SAFARI/" + matcher.group(2);
            }
        }
        return browser;
    }
}
