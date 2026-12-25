package com.barokey.keyboard.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateCheckerTest {

    @Test
    fun testParseVersionJsonValid() {
        val json = """
            {
              "versionCode": 12,
              "versionName": "1.4.2",
              "apkUrl": "https://github.com/Supermanpunch7/barokey-keyboard/releases/latest/download/BaroKey-latest.apk",
              "notes": "자동 교정 속도 개선"
            }
        """.trimIndent()

        val info = UpdateChecker.parseVersionJson(json)
        assertNotNull(info)
        assertEquals(12, info!!.versionCode)
        assertEquals("1.4.2", info.versionName)
        assertEquals("자동 교정 속도 개선", info.notes)
    }

    @Test
    fun testParseVersionJsonRejectsInvalid() {
        assertNull(UpdateChecker.parseVersionJson("""{"versionCode":0,"versionName":""}"""))
        assertNull(UpdateChecker.parseVersionJson("not json"))
    }

    @Test
    fun testParseGitHubReleaseApiFallback() {
        val apiJson = """
            {
              "tag_name": "v1.4.7",
              "body": "버그 수정\n<!-- versionCode: 17 -->",
              "assets": [
                {
                  "name": "BaroKey-latest.apk",
                  "browser_download_url": "https://example.com/BaroKey-latest.apk"
                }
              ]
            }
        """.trimIndent()

        val info = UpdateChecker.parseGitHubReleaseApi(apiJson)
        assertNotNull(info)
        assertEquals(17, info!!.versionCode)
        assertEquals("1.4.7", info.versionName)
        assertEquals("https://example.com/BaroKey-latest.apk", info.apkUrl)
    }
}
