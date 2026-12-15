package com.beibei.voice;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class ServerAddressTest {
    @Test public void newInstallOrBlankUsesPersonalEndpoint() {
        assertEquals("https://ly-ly-voice.vercel.app", ServerAddress.resolve(null));
        assertEquals(ServerAddress.DEFAULT, ServerAddress.resolve("   "));
    }

    @Test public void preservesExistingOverride() {
        assertEquals("https://custom.example/base", ServerAddress.resolve(" https://custom.example/base/ "));
    }
}
