package com.greeeatt.zapretandroid.core

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StrategyCompilerTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun translatesMultisplitToTpwsAndFlagsRawPacketFakes() {
        val root = folder.root
        val bat = """
            start "Zapret" /min "%BIN%winws2.exe" --wf-tcp-out=80,443 ^
            --lua-init=@"%LUA%blobs.lua" ^
            --new ^
            --name="Youtube" ^
            --filter-tcp=443 ^
            --hostlist="%LISTS%list-google.txt" ^
            --payload=tls_client_hello ^
            --lua-desync=multisplit:pos=1:seqovl=681:seqovl_pattern=tls_google ^
            --lua-desync=fake:blob=tls_google:repeats=5
        """.trimIndent()
        val compiled = StrategyCompiler.compileSource(bat, root, AppSettings(youtubeWsMode = "disabled"))
        assertTrue(compiled.canRun)
        assertTrue(compiled.arguments.contains("--split-pos=1"))
        assertTrue(compiled.arguments.contains("--filter-tcp=443"))
        assertTrue(compiled.arguments.any { it.startsWith("--hostlist=") })
        assertTrue(compiled.unsupportedActions.any { it.contains("fake raw") })
        assertTrue(compiled.unsupportedActions.any { it.contains("seqovl") })
        assertFalse(compiled.arguments.any { it.startsWith("--wf-") })
    }

    @Test
    fun preservesOriginalUserModeDefaults() {
        val settings = AppSettings()
        assertEquals("disabled", settings.gameFilterMode)
        assertEquals("1024-65535", settings.gameTcpPorts)
        assertEquals("1024-65535", settings.gameUdpPorts)
        assertEquals("none", settings.ipSetMode)
        assertEquals("ws-disorder", settings.youtubeWsMode)
    }

    @Test
    fun intersectsOriginalWinDivertTcpFilterWithProfilePorts() {
        val bat = """
            start "Zapret" /min "%BIN%winws2.exe" --wf-tcp-out=80,443,2053,%GameFilterTCP% ^
            --lua-init=@"%LUA%blobs.lua" ^
            --new ^
            --filter-tcp=443,8443 ^
            --payload=tls_client_hello ^
            --lua-desync=multisplit:pos=1
        """.trimIndent()
        val compiled = StrategyCompiler.compileSource(
            bat,
            folder.root,
            AppSettings(youtubeWsMode = "disabled", gameFilterMode = "disabled")
        )
        assertTrue(compiled.arguments.contains("--filter-tcp=443"))
        assertFalse(compiled.arguments.contains("--filter-tcp=443,8443"))
    }

    @Test
    fun reportsAuxiliaryYoutubeProfileSeparatelyFromUnsupportedBatProfile() {
        val bat = """
            start "Zapret" /min "%BIN%winws2.exe" --wf-tcp-out=80,443,%GameFilterTCP% ^
            --new ^
            --filter-udp=443 ^
            --payload=quic_initial ^
            --lua-desync=fake:blob=quic_google:repeats=5
        """.trimIndent()
        val compiled = StrategyCompiler.compileSource(
            bat,
            folder.root,
            AppSettings(youtubeWsMode = "ws-disorder")
        )
        assertEquals(0, compiled.compatibleProfiles)
        assertEquals(1, compiled.auxiliaryProfiles)
        assertTrue(compiled.canRun)
        assertTrue(compiled.unsupportedActions.any { it.contains("UDP") })
    }

    @Test
    fun rawOnlyProfileDoesNotStartWhenYoutubeWsIsDisabled() {
        val bat = """
            start "Zapret" /min "%BIN%winws2.exe" --wf-tcp-out=80,443,%GameFilterTCP% ^
            --new ^
            --filter-udp=443 ^
            --payload=quic_initial ^
            --lua-desync=fake:blob=quic_google:repeats=5
        """.trimIndent()
        val compiled = StrategyCompiler.compileSource(
            bat,
            folder.root,
            AppSettings(youtubeWsMode = "disabled")
        )
        assertEquals(0, compiled.compatibleProfiles)
        assertEquals(0, compiled.auxiliaryProfiles)
        assertFalse(compiled.canRun)
    }

    @Test
    fun validatesPortRanges() {
        assertTrue(AppSettings.validPortExpression("1024-1934,1936-65535"))
        assertFalse(AppSettings.validPortExpression("0,443"))
        assertFalse(AppSettings.validPortExpression("65536"))
        assertFalse(AppSettings.validPortExpression("500-400"))
    }
}
