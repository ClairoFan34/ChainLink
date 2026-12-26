package dev.chainlink.core.world;

import dev.chainlink.core.world.SharedInfo.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SharedInfoTest {
    private final Player sam = new Player(UUID.randomUUID(), "Sam"), alex = new Player(UUID.randomUUID(), "Alex_1");
    private final UUID session = UUID.randomUUID();

    @Test
    void comesBackTheSame() {
        SharedInfo info = new SharedInfo(sam, List.of(sam, alex), List.of(), session, "1:abc");
        assertEquals(info, SharedInfo.decode(info.encode()));
    }

    @Test
    void listsEachPlayerOnce() {
        assertEquals(List.of(sam, alex), new SharedInfo(sam, List.of(sam, alex, sam), List.of(), session, "").members());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "[]", "{}", "{\"host\":1}", "not json",
            "{\"host\":{\"id\":\"1\",\"name\":\"Sam\"},\"members\":[],\"allowed\":[],\"mods\":\"\"}"})
    void refusesDamagedText(String text) {
        assertThrows(IllegalArgumentException.class, () -> SharedInfo.decode(text));
    }

    @Test
    void refusesNamesThatArentMinecraftNames() {
        String text = new SharedInfo(sam, List.of(sam), List.of(), session, "").encode();
        assertThrows(IllegalArgumentException.class, () -> SharedInfo.decode(text.replace("Sam", "\u00a7cSam Smith")));
    }
}
