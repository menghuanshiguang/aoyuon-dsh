package io.aoyuon.dsh.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ContentDigestTest {
    @Test
    fun matchesThePublishedSha256Vector() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ContentDigest.sha256Hex("abc"))
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            ContentDigest.sha256Hex(""))
    }

    @Test
    fun distinguishesTextOfEqualLength() {
        assertEquals(ContentDigest.sha256Hex("Reading the file.").length, 64)
        // Same length, one character moved: the digest is the only thing that tells them apart.
        assertEquals(false,
            ContentDigest.sha256Hex("Reading the file.") == ContentDigest.sha256Hex("Reading the fiLe."))
    }
}
