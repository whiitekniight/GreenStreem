package com.example.greenstreem

import com.wireguard.crypto.KeyPair
import org.junit.Assert.*
import org.junit.Test

class VpnTest {
    private val fixture = """
        [Interface]
        Address = 10.1.2.3/32
        DNS = 10.1.2.1
        PrivateKey = ${KeyPair().privateKey.toBase64()}
        IncludedApplications = other.app
        [Peer]
        PublicKey = ${KeyPair().publicKey.toBase64()}
        Endpoint = 192.0.2.2:51820
        AllowedIPs = 0.0.0.0/0
    """.trimIndent()

    @Test fun onlyPlayerCanUseImportedProfile() {
        val config = PlayerVpn.parse("com.example.greenstreem",fixture.toByteArray())
        assertEquals(setOf("com.example.greenstreem"),config.`interface`.includedApplications)
        assertEquals(1,config.peers.size)
    }

    @Test fun protonSetupAndStatus() {
        assertNotEquals(profileKey(PROTON),profileKey(MANUAL))
        assertFalse(recentHandshake(500000,0))
        assertFalse(recentHandshake(500000,310000))
        assertTrue(recentHandshake(500000,499000))
        val profile = "# NL-FREE example\n" + fixture.replace("0.0.0.0/0","0.0.0.0/0, ::/0")
        val peer = PlayerVpn.parse("com.example.greenstreem",profile.toByteArray()).peers.single()
        assertEquals(25,peer.persistentKeepalive.get())
        assertEquals(2,peer.allowedIps.size)
    }

    @Test fun rejectsPartialRoute() {
        assertThrows(IllegalArgumentException::class.java) {
            PlayerVpn.parse("com.example.greenstreem",fixture.replace("0.0.0.0/0","10.0.0.0/8").toByteArray())
        }
    }
}
