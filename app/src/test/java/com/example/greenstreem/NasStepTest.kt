package com.example.greenstreem

import org.junit.Assert.*
import org.junit.Test

class NasStepTest {
    @Test fun signingIsAvailableForEveryModernRecordingDialect() {
        val ctx=SmbBrowser.context("example","sample",SmbBrowser.Mode.AUTO)
        try {
            for (dialect in listOf(0x202,0x210,0x300,0x302)) {
                jcifs.internal.smb2.Smb2SigningDigest(ByteArray(16),dialect,null)
            }
        } finally { ctx.close() }
    }

    @Test fun componentFailureDoesNotBlameNasLogin() {
        val problem=NasStep.FOLDERS.problem(jcifs.smb.SmbException("private",java.security.NoSuchAlgorithmException("private")))
        assertEquals("SMB support unavailable",problem.first)
        assertFalse(problem.toString().contains("private"))
    }

    @Test fun loginRefusalDoesNotBlamePasswordOrRevealExceptionDetails() {
        val refusal=jcifs.smb.SmbException(jcifs.smb.NtStatus.NT_STATUS_LOGON_FAILURE,false)
        refusal.stackTrace=arrayOf(StackTraceElement("jcifs.smb.SmbTransportImpl","checkStatus",null,0))
        val problem=NasStep.SHARES.problem(java.io.IOException("private",refusal))
        assertTrue(problem.second.contains("NAS C000006D"))
        assertTrue(problem.second.contains("physical remote"))
        assertFalse(problem.toString().contains("wrong password",ignoreCase=true))
        assertFalse(problem.toString().contains("private"))
    }

    @Test fun newNasSupportsSmb3WithoutChangingLegacySetup() {
        val modern=SmbBrowser.context("sample","example",SmbBrowser.Mode.AUTO)
        val legacy=SmbBrowser.context("sample","example")
        try {
            assertEquals(jcifs.DialectVersion.SMB202,modern.config.minimumVersion)
            assertEquals(jcifs.DialectVersion.SMB302,modern.config.maximumVersion)
            assertTrue(modern.config.isUseSMB2OnlyNegotiation)
            assertFalse(modern.config.isAllowGuestFallback)
            assertEquals("sample",(modern.credentials as jcifs.smb.NtlmPasswordAuthenticator).username)
            assertEquals(jcifs.DialectVersion.SMB210,legacy.config.maximumVersion)
        } finally { modern.close();legacy.close() }
    }
    @Test fun compatibilityIsExplicitSignedAndSavedWithTheJob() {
        val mode=SmbBrowser.Mode.SIGNED_21
        assertEquals(mode,SmbBrowser.Mode.forProfile(mode.prefix+"123"))
        assertEquals(SmbBrowser.Mode.AUTO,SmbBrowser.Mode.forProfile("smb3-old"))
        assertEquals(SmbBrowser.Mode.LEGACY,SmbBrowser.Mode.forProfile(""))
        assertEquals(SmbBrowser.Mode.LEGACY,SmbBrowser.Mode.forProfile("old-id"))
        val ctx=SmbBrowser.context("sample","example",mode)
        try {
            assertEquals(jcifs.DialectVersion.SMB210,ctx.config.minimumVersion)
            assertEquals(jcifs.DialectVersion.SMB210,ctx.config.maximumVersion)
            assertTrue(ctx.config.isSigningEnforced)
            assertTrue(ctx.config.isUseSMB2OnlyNegotiation)
            assertFalse(ctx.config.isPort139FailoverEnabled)
            assertFalse(ctx.config.isAllowGuestFallback)
        } finally { ctx.close() }
    }

    @Test fun customFolderStaysInsideShare() {
        for (name in listOf("Recordings","My Shows","Family TV 2")) assertTrue(NasStep.validFolder(name))
        for (name in listOf("..","../tv","a/b","a\\b","bad?",".. ", "AUX","a".repeat(61))) assertFalse(NasStep.validFolder(name))
    }
    @Test fun blankShareIsNotAFolderFailure() {
        val failure=NasStep.SHARES.problem(java.io.IOException("private details"))
        assertEquals("Couldn't list shared folders",failure.first)
        assertTrue(failure.second.contains("video"))
        assertFalse(failure.toString().contains("private details"))
    }
    @Test fun connectionFailuresDoNotBlameCredentials() {
        assertEquals("NAS name not found",NasStep.SHARES.problem(java.io.IOException(java.net.UnknownHostException())).first)
        assertEquals("Cannot reach the NAS",NasStep.FOLDERS.problem(java.net.SocketTimeoutException()).first)
    }
    @Test fun creationAndWriteErrorsAreDistinct() {
        assertNotEquals(NasStep.CREATE.problem(Exception()),NasStep.WRITE.problem(Exception()))
    }
}
