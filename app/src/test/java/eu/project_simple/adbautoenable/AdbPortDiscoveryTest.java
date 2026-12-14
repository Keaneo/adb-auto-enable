package eu.project_simple.adbautoenable;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class AdbPortDiscoveryTest {
    @Test public void acceptsOnlyAdbConnectServiceTypes() {
        assertTrue(AdbPortDiscovery.isConnectionType("_adb._tcp"));
        assertTrue(AdbPortDiscovery.isConnectionType("_adb-tls-connect._tcp."));
        assertTrue(AdbPortDiscovery.isConnectionType("._ADB-TLS-CONNECT._TCP.local."));
        assertTrue(AdbPortDiscovery.isConnectionType("_adb._tcp.local"));
        assertFalse(AdbPortDiscovery.isConnectionType(null));
        assertFalse(AdbPortDiscovery.isConnectionType(""));
        assertFalse(AdbPortDiscovery.isConnectionType("_adb-tls-pairing._tcp.local."));
        assertFalse(AdbPortDiscovery.isConnectionType("_adb-tls-connect._udp."));
        assertFalse(AdbPortDiscovery.isConnectionType("_http._tcp"));
        assertFalse(AdbPortDiscovery.isConnectionType("_adb._tcp.example.org."));
    }

    @Test public void identifiesTlsUpgradeSeparatelyFromClassicListeners() {
        assertEquals("Wireless debugging (TLS)", AdbPortDiscovery.classifyReply(header("STLS", 0x01000000, 0, 0)));
        assertEquals("ADB over TCP/IP", AdbPortDiscovery.classifyReply(header("AUTH", 1, 0, 20)));
        assertEquals("ADB over TCP/IP", AdbPortDiscovery.classifyReply(header("CNXN", 0x01000001, 262144, 48)));
    }

    @Test public void rejectsTruncatedAndUnrelatedReplies() {
        assertNull(AdbPortDiscovery.classifyReply(null));
        assertNull(AdbPortDiscovery.classifyReply(new byte[0]));
        assertNull(AdbPortDiscovery.classifyReply(new byte[23]));
        assertNull(AdbPortDiscovery.classifyReply(new byte[25]));
        assertNull(AdbPortDiscovery.classifyReply(header("OPEN", 1, 0, 20)));
        byte[] badMagic = header("STLS", 0x01000000, 0, 0);
        badMagic[23] ^= 1;
        assertNull(AdbPortDiscovery.classifyReply(badMagic));
    }

    @Test public void rejectsMalformedHandshakeFieldsAndClientResponses() {
        assertNull(AdbPortDiscovery.classifyReply(header("STLS", 0, 0, 0)));
        assertNull(AdbPortDiscovery.classifyReply(header("STLS", 0x01000000, 0, 10)));
        assertNull(AdbPortDiscovery.classifyReply(header("AUTH", 1, 0, 0)));
        assertNull(AdbPortDiscovery.classifyReply(header("AUTH", 2, 0, 20)));
        assertNull(AdbPortDiscovery.classifyReply(header("CNXN", 0x01000001, 4096, -1)));
        assertNull(AdbPortDiscovery.classifyReply(header("CNXN", 0x01000001, 4096, 4097)));
    }

    private static byte[] header(String command, int arg0, int arg1, int length) {
        ByteBuffer bytes = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        bytes.put(command.getBytes(StandardCharsets.US_ASCII));
        bytes.putInt(arg0).putInt(arg1).putInt(length).putInt(0).putInt(~bytes.getInt(0));
        return bytes.array();
    }
}
