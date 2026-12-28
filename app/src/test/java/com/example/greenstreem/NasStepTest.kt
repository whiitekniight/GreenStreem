package com.example.greenstreem

import org.junit.Assert.*
import org.junit.Test

class NasStepTest {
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
