package dev.chainlink.core.share;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WebhookTest {
    private static final String GOOD = "https://discord.com/api/webhooks/123456789012345678/abcdefghijklmnopqrstuvwxyz_-0123456789ABCD";

    @Test
    void acceptsDiscordWebhooks() {
        assertTrue(Webhook.parse(GOOD).isPresent());
        assertTrue(Webhook.parse("  " + GOOD + "/  ").isPresent());
        assertTrue(Webhook.parse(GOOD.replace("discord.com", "discordapp.com")).isPresent());
        assertTrue(Webhook.parse(GOOD.replace("/api/", "/api/v10/")).isPresent());
    }

    @Test
    void rejectsEverythingElse() {
        assertTrue(Webhook.parse(GOOD.replace("https", "http")).isEmpty());
        assertTrue(Webhook.parse(GOOD.replace("discord.com", "evil.com")).isEmpty());
        assertTrue(Webhook.parse(GOOD.replace("discord.com", "discord.com.evil.com")).isEmpty());
        assertTrue(Webhook.parse(GOOD + "?wait=true").isEmpty());
        assertTrue(Webhook.parse(GOOD.replace("discord.com", "discord.com:8443")).isEmpty());
        assertTrue(Webhook.parse("https://user@discord.com/api/webhooks/123456789012345678/abcdefghijklmnopqrstuvwxyz").isEmpty());
        assertTrue(Webhook.parse("https://discord.com/api/webhooks/abc/def").isEmpty());
        assertTrue(Webhook.parse("").isEmpty());
        assertTrue(Webhook.parse(null).isEmpty());
    }

    @Test
    void neverPrintsTheToken() {
        Webhook w = Webhook.parse(GOOD).orElseThrow();
        assertFalse(w.toString().contains("abcdefghij"));
        assertFalse(w.label().contains("123456789012345678"));
        assertTrue(w.label().endsWith("5678"));
    }

    @Test
    void bodyIsSafeJsonWithoutMentions() {
        String b = Webhook.body("Steve", "My \"World\" @everyone\n", "a.b.e4mc.link");
        assertTrue(b.contains("\\\"World\\\""));
        assertFalse(b.contains("@everyone"));
        assertFalse(b.contains("\n"));
        assertTrue(b.contains("\"allowed_mentions\":{\"parse\":[]}"));
        assertTrue(b.contains("`a.b.e4mc.link`"));
    }
}
