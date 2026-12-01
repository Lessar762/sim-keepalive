package local.pixel.simkeepalive;

enum ProbeEndpoint {
    CN_IP("国内 · IP", null, "223.5.5.5", null,
            "/dns-query?dns=AAABAAABAAAAAAAAB2V4YW1wbGUDY29tAAABAAE", 200),
    CN_DOMAIN("国内 · 域名", "wifi.vivo.com.cn", null, null, "/generate_204", 204),
    GLOBAL_IP("国外 · IP", null, "1.1.1.1", "2606:4700:4700::1111", "/cdn-cgi/trace", 200),
    GLOBAL_DOMAIN("国外 · 域名", "cp.cloudflare.com", null, null, "/generate_204", 204);

    final String label;
    final String domain;
    final String ipv4;
    final String ipv6;
    final String path;
    final int expectedStatus;

    ProbeEndpoint(String label, String domain, String ipv4, String ipv6, String path,
                  int expectedStatus) {
        this.label = label;
        this.domain = domain;
        this.ipv4 = ipv4;
        this.ipv6 = ipv6;
        this.path = path;
        this.expectedStatus = expectedStatus;
    }

    static ProbeEndpoint fromName(String name) {
        if (name != null) {
            for (ProbeEndpoint endpoint : values()) {
                if (endpoint.name().equals(name)) return endpoint;
            }
        }
        return CN_IP;
    }

    @Override public String toString() { return label; }
}
