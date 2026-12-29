package com.ozara.plus.supabase

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.ozara.plus.activities.AdminAdvancedPanels
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OzaraSupabaseServerPoolTest {

    private lateinit var context: Context

    private fun fakeJwt(role: String): String {
        val header = Base64.encodeToString(
            """{"alg":"HS256","typ":"JWT"}""".toByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        val payload = Base64.encodeToString(
            """{"role":"$role","iss":"supabase"}""".toByteArray(),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
        )
        return "$header.$payload.signature_placeholder"
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ozara_supabase_server_pool", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        OzaraSupabaseServerPool.init(context)
    }

    @Test
    fun `isSecretKey blocks secret and service_role keys but allows publishable and anon keys`() {
        assertTrue(OzaraSupabaseServerPool.isSecretKey("sb_secret_fake_test_only_123456"))
        assertTrue(OzaraSupabaseServerPool.isSecretKey(fakeJwt("service_role")))
        assertTrue(OzaraSupabaseServerPool.isSecretKey(fakeJwt("supabase_admin")))

        assertFalse(OzaraSupabaseServerPool.isSecretKey("sb_publishable_fake_test_only_123456"))
        assertFalse(OzaraSupabaseServerPool.isSecretKey(fakeJwt("anon")))
        assertFalse(OzaraSupabaseServerPool.isSecretKey(""))
    }

    @Test
    fun `maskKey never exposes full publishable or secret key`() {
        val pub = "sb_publishable_abcdefghij_1234"
        val masked = OzaraSupabaseServerPool.maskKey(pub)
        assertTrue(masked.startsWith("sb_publish"))
        assertTrue(masked.endsWith("1234"))
        assertFalse(masked.contains("abcdefghij"))

        assertEquals(
            "BLOCKED (secret key)",
            OzaraSupabaseServerPool.maskKey("sb_secret_fake_test_only_9999")
        )
        assertEquals("Not set", OzaraSupabaseServerPool.maskKey("SUPABASE_ANON_KEY_DEFAULT_VALUE"))
    }

    @Test
    fun `isValidHttpsEndpoint accepts public https and rejects insecure or private hosts`() {
        assertTrue(OzaraSupabaseServerPool.isValidHttpsEndpoint("https://exampleproj.supabase.co"))
        assertTrue(OzaraSupabaseServerPool.isValidHttpsEndpoint("https://api.myozara.org/"))

        assertFalse(OzaraSupabaseServerPool.isValidHttpsEndpoint("http://exampleproj.supabase.co"))
        assertFalse(OzaraSupabaseServerPool.isValidHttpsEndpoint("https://localhost:8443"))
        assertFalse(OzaraSupabaseServerPool.isValidHttpsEndpoint("https://127.0.0.1"))
        assertFalse(OzaraSupabaseServerPool.isValidHttpsEndpoint("https://10.0.0.5"))
        assertFalse(OzaraSupabaseServerPool.isValidHttpsEndpoint("https://192.168.1.10"))
        assertFalse(OzaraSupabaseServerPool.isValidHttpsEndpoint("https://172.16.0.1"))
        assertFalse(OzaraSupabaseServerPool.isValidHttpsEndpoint("SUPABASE_URL_DEFAULT_VALUE"))
    }

    @Test
    fun `upsertCustomSlot rejects secret keys and supports lifecycle with auto-switch log`() {
        val blocked = OzaraSupabaseServerPool.upsertCustomSlot(
            context = context,
            existingId = null,
            label = "Unsafe Slot",
            url = "https://proj-a.supabase.co",
            publishableKey = "sb_secret_fake_test_blocked",
            enabled = true
        )
        assertTrue(blocked.isFailure)

        val slotA = OzaraSupabaseServerPool.upsertCustomSlot(
            context = context,
            existingId = null,
            label = "EU Slot",
            url = "https://proj-a.supabase.co",
            publishableKey = "sb_publishable_fake_alpha_1111",
            enabled = true
        ).getOrThrow()

        val slotB = OzaraSupabaseServerPool.upsertCustomSlot(
            context = context,
            existingId = null,
            label = "US Slot",
            url = "https://proj-b.supabase.co",
            publishableKey = "sb_publishable_fake_beta_2222",
            enabled = true
        ).getOrThrow()

        assertTrue(OzaraSupabaseServerPool.setActiveSlot(context, slotA.id, "Manual test", isAutomatic = false))
        assertEquals(slotA.id, OzaraSupabaseServerPool.getActiveSlot(context).id)

        OzaraSupabaseServerPool.setAutoSwitchEnabled(context, true)
        assertTrue(OzaraSupabaseServerPool.isAutoSwitchEnabled(context))

        // Disabling active slot auto-switches to next enabled configured slot
        assertTrue(OzaraSupabaseServerPool.setSlotEnabled(context, slotA.id, false))
        assertEquals(slotB.id, OzaraSupabaseServerPool.getActiveSlot(context).id)

        // Deleting active slot falls back cleanly and records switch log
        OzaraSupabaseServerPool.setSlotEnabled(context, slotA.id, true)
        assertTrue(OzaraSupabaseServerPool.deleteCustomSlot(context, slotB.id))
        assertEquals(slotA.id, OzaraSupabaseServerPool.getActiveSlot(context).id)

        val log = OzaraSupabaseServerPool.getSwitchLog(context)
        assertTrue(log.isNotEmpty())
        assertTrue(log.first().isAutomatic)
    }

    @Test
    fun `status badges accurately reflect all real Supabase probe states`() {
        fun slotWith(status: String, latency: Long = 120L, enabled: Boolean = true) = SupabaseServerSlot(
            id = "s1",
            label = "Slot A",
            url = "https://proj-a.supabase.co",
            publishableKey = "sb_publishable_fake_alpha_1111",
            enabled = enabled,
            lastStatus = status,
            lastLatencyMs = latency
        )

        assertEquals("LIVE 120ms", AdminAdvancedPanels.supabaseStatusBadge(slotWith("LIVE")).first)
        assertEquals("ONLINE 90ms", AdminAdvancedPanels.supabaseStatusBadge(slotWith("ONLINE", 90L)).first)
        assertEquals("RLS OK 80ms", AdminAdvancedPanels.supabaseStatusBadge(slotWith("RLS_ACTIVE", 80L)).first)
        assertEquals("SCHEMA TODO", AdminAdvancedPanels.supabaseStatusBadge(slotWith("SCHEMA_MISSING")).first)
        assertEquals("BAD KEY", AdminAdvancedPanels.supabaseStatusBadge(slotWith("KEY_INVALID")).first)
        assertEquals("OFFLINE", AdminAdvancedPanels.supabaseStatusBadge(slotWith("OFFLINE")).first)
        assertEquals("ERROR", AdminAdvancedPanels.supabaseStatusBadge(slotWith("ERROR")).first)
        assertEquals("READY", AdminAdvancedPanels.supabaseStatusBadge(slotWith("UNCHECKED")).first)
        assertEquals("DISABLED", AdminAdvancedPanels.supabaseStatusBadge(slotWith("LIVE", enabled = false)).first)
    }

    @Test
    fun `ping returns unconfigured result when no slot is configured`() = runBlocking {
        val res = OzaraSupabaseClient.ping(context)
        assertFalse(res.configured)
        assertFalse(res.reachable)
        assertEquals(0, res.statusCode)
    }
}
