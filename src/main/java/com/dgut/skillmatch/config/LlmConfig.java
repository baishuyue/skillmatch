package com.dgut.skillmatch.config;

import java.net.URI;
import java.util.Set;

/** 内部 HTTP 客户端配置。应用运行时的密钥只由管理员保管器提供。 */
public record LlmConfig(boolean enabled, String baseUrl, String apiKey, String model,
                        int timeoutSeconds, int dailyLimit) {
    public static final String DEEPSEEK_BASE = "https://api.deepseek.com";
    public static final String DEEPSEEK_MODEL = "deepseek-flash";
    private static final Set<String> PATHS = Set.of("", "/v1", "/chat/completions", "/v1/chat/completions");

    public LlmConfig {
        baseUrl = baseUrl == null ? "" : baseUrl.trim();
        apiKey = apiKey == null ? "" : apiKey.strip();
        model = model == null ? "" : model.trim();
        if (timeoutSeconds <= 0) timeoutSeconds = 8;
        timeoutSeconds = Math.min(timeoutSeconds, 90);
        if (dailyLimit <= 0) dailyLimit = 20;
    }

    public static LlmConfig deepSeek(String runtimeKey) {
        return new LlmConfig(true, DEEPSEEK_BASE, runtimeKey, DEEPSEEK_MODEL, 25, 20);
    }

    public boolean ready() {
        return enabled && endpoint() != null && apiKey.matches("[!-~]{1,512}")
                && model.matches("[a-zA-Z0-9._:-]{1,50}") && !model.startsWith("sk-")
                && !model.equals(apiKey);
    }

    /** 仅允许受信 HTTPS 站点及显式端口的本机开发服务；禁止重定向、内网地址与 URL 凭据。 */
    public URI endpoint() {
        try {
            URI base = URI.create(baseUrl);
            String host = base.getHost();
            if (host == null || base.getRawUserInfo() != null || base.getRawQuery() != null
                    || base.getRawFragment() != null) return null;
            boolean official = ("api.deepseek.com".equalsIgnoreCase(host) || "api.openai.com".equalsIgnoreCase(host))
                    && "https".equalsIgnoreCase(base.getScheme()) && (base.getPort() == -1 || base.getPort() == 443);
            boolean local = "127.0.0.1".equals(host) && "http".equalsIgnoreCase(base.getScheme())
                    && base.getPort() > 0 && base.getPort() <= 65535;
            if (!official && !local) return null;
            String path = base.getRawPath().replaceFirst("/$", "");
            if (!PATHS.contains(path)) return null;
            return base.resolve(path.endsWith("/chat/completions") ? path : path + "/chat/completions");
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public String provider() {
        if (!ready()) return "DeepSeek";
        return switch (endpoint().getHost().toLowerCase(java.util.Locale.ROOT)) {
            case "api.deepseek.com" -> "DeepSeek";
            case "api.openai.com" -> "OpenAI";
            default -> "本机接口";
        };
    }

    @Override
    public String toString() {
        return "LlmConfig[enabled=" + enabled + ", ready=" + ready() + "]";
    }
}
