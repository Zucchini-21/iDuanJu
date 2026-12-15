package app.iduanju.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalQrCodeTest {

    @Test
    fun localQrCodeEncodesShortAndLongUrlsUpToVersion10() {
        val shortUrl = "https://example.com/login?codekey=000000000000"
        val mShort = LocalQrCode.encodeMatrix(shortUrl)
        assertNotNull(mShort)
        assertEquals(33, mShort!!.size) // Version 4

        val longUrl = "https://example.com/ucenter_web/app/sdk-next?device_platform=PC&next_url=" +
            "https%3A%2F%2Fexample.com%2Fucenter_web%2Fapp%2Fsdk-next&qr_source_aid=386088&token=" +
            "0".repeat(32) + "_lq&uc_sdk=scan-auth"
        assertTrue(longUrl.toByteArray(Charsets.UTF_8).size > 106)
        val mLong = LocalQrCode.encodeMatrix(longUrl)
        assertNotNull("LocalQrCode must encode long login URLs without returning null", mLong)
        assertEquals(53, mLong!!.size) // Version 9 (<=230 bytes)

        val v10Payload = "https://example.com/" + "a".repeat(240)
        val mV10 = LocalQrCode.encodeMatrix(v10Payload)
        assertNotNull(mV10)
        assertEquals(57, mV10!!.size) // Version 10 (<=271 bytes)

        assertNull(LocalQrCode.encodeMatrix("a".repeat(272)))
    }
}
