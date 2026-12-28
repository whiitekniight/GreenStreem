package com.example.greenstreem

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RecordingLocalPathsTest {
    @org.junit.Test fun nasStorageLabelIncludesHostAndFolderWithoutLogin() {
        org.junit.Assert.assertEquals("NAS  ·  192.168.1.16/video/Recordings",
            RecordingLocalPaths.nasLabel("192.168.1.16","video","Recordings"))
        org.junit.Assert.assertEquals("NAS  ·  server/video",
            RecordingLocalPaths.nasLabel("smb://user:secret@server/","video",""))
    }

    @Test fun recordingsStayInsideTheChosenFolder() {
        val folder=File(System.getProperty("java.io.tmpdir"),"greenstreem-folder-test")
        assertEquals(File(folder,"Show episode.ts").canonicalFile,RecordingLocalPaths.child(folder,"Show episode.ts"))
        for(name in listOf("",".","..","../other.ts","child/other.ts","child\\other.ts","/other.ts"))
            assertTrue("Reject $name",runCatching { RecordingLocalPaths.child(folder,name) }.isFailure)
    }
}
