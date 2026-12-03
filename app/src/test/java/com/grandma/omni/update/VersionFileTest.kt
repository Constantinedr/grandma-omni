package com.grandma.omni.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VersionFileTest {

    @Test
    fun readsVersionCode_asWrittenByCi() {
        assertEquals(45L, parseVersionFile("versionCode=45\n"))
    }

    @Test
    fun ignoresBomCommentsBlankLinesSpacesAndOtherKeys() {
        val text = "﻿# Omni\n\nversionName = 0.1.45\r\n  versionCode = 45  \r\n"
        assertEquals(45L, parseVersionFile(text))
    }

    @Test
    fun missingOrInvalidVersionCode_isNull() {
        assertNull(parseVersionFile(""))
        assertNull(parseVersionFile("versionName=0.1.45"))
        assertNull(parseVersionFile("versionCode=abc"))
        assertNull(parseVersionFile("versionCode=0"))
        assertNull(parseVersionFile("versionCode=-3"))
        assertNull(parseVersionFile("<!DOCTYPE html><html>Not Found</html>"))
    }
}
