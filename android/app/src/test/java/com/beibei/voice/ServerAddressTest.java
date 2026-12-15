package com.beibei.voice;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class ServerAddressTest {
    @Test public void newInstallOrBlankUsesPersonalEndpoint() {
        assertEquals("https://ly-ly-voice.vercel.app", ServerAddress.resolve(null));
        assertEquals(ServerAddress.DEFAULT, ServerAddress.resolve("   "));
    }

    @Test public void validatesServerFieldBeforeSendingPairingPassword() {
        org.junit.Assert.assertTrue(ServerAddress.isValidHttpsBase(ServerAddress.DEFAULT));
        org.junit.Assert.assertTrue(ServerAddress.isValidHttpsBase("https://custom.example/base"));
        org.junit.Assert.assertFalse(ServerAddress.isValidHttpsBase("http://custom.example"));
        org.junit.Assert.assertFalse(ServerAddress.isValidHttpsBase("https://user@custom.example"));
        org.junit.Assert.assertFalse(ServerAddress.isValidHttpsBase("https://custom.example?x=1"));
    }

    @Test public void preservesExistingOverride() {
        assertEquals("https://custom.example/base", ServerAddress.resolve(" https://custom.example/base/ "));
    }
}
