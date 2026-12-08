package com.ibraprogram.ibraandroid

import com.ibraprogram.ibraandroid.data.ApkFile
import com.ibraprogram.ibraandroid.data.CatalogParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogParserTest {

    private val json = """
    {"schema":1,"site":"https://ibraprogram.netlify.app/","generatedAt":"2026-12-08T10:00:00+00:00",
     "apps":[
      {"repo":"ibra-qitv","kind":"android","name":"IBRA QITV","description":"قنوات","about":"شرح",
       "version":"v1.0.0","versionName":"1.0.0","versionCode":3,"package":"com.ibraprogram.qitv","minSdk":26,
       "size":1000,"icon":null,"screenshots":["https://x/a.png"],"platforms":["android"],
       "apks":[{"name":"a-arm64.apk","url":"https://x/a-arm64.apk","size":10,"abi":"arm64-v8a"},
               {"name":"a-universal.apk","url":"https://x/a-universal.apk","size":20,"abi":"universal"}]},
      {"repo":"ibra-lens","kind":"other","name":"IBRA LENS","platforms":["windows"]},
      {"repo":"","kind":"android"}
     ]}
    """.trimIndent()

    @Test fun parsesApps() {
        val c = CatalogParser.parse(json)
        assertEquals(2, c.apps.size)
        val q = c.apps[0]
        assertTrue(q.isAndroid)
        assertEquals("com.ibraprogram.qitv", q.packageName)
        assertEquals(3L, q.versionCode)
        assertEquals(26, q.minSdk)
        assertNull(q.icon)
        assertEquals("1.0.0", q.displayVersion)
        assertFalse(c.apps[1].isAndroid)
        assertNull(c.apps[1].packageName)
    }

    @Test fun picksUniversalThenDeviceAbi() {
        val apks = listOf(
            ApkFile("a-arm64.apk", "u1", 1, "arm64-v8a"),
            ApkFile("a-v7.apk", "u2", 1, "armeabi-v7a"),
        )
        assertEquals("u2", CatalogParser.pickApk(apks, listOf("armeabi-v7a"))?.url)
        assertEquals("u1", CatalogParser.pickApk(apks, listOf("arm64-v8a", "armeabi-v7a"))?.url)
        val withUniversal = apks + ApkFile("a.apk", "u3", 1, "universal")
        assertEquals("u3", CatalogParser.pickApk(withUniversal, listOf("arm64-v8a"))?.url)
        assertNull(CatalogParser.pickApk(emptyList(), listOf("x86")))
    }

    @Test fun controlPanelHidesRenamesAndOrders() {
        val c = CatalogParser.parse(json)
        val ctl = CatalogParser.parseControl("""
            {"autoPublish":false,"showOther":false,"updatedAt":"2026-12-08T07:00:00Z",
             "apps":{"ibra-qitv":{"visible":true,"name":"قنوات","icon":"javascript:bad"},
                     "ibra-lens":{"visible":true}}}
        """.trimIndent())
        val applied = CatalogParser.applyControl(c, ctl)
        assertEquals(listOf("ibra-qitv"), applied.apps.map { it.repo }) // PC programs turned off
        assertEquals("قنوات", applied.apps[0].name)
        assertNull(applied.apps[0].icon)
        assertEquals(2, applied.all.size)

        val notConfigured = CatalogParser.applyControl(c, CatalogParser.parseControl("""{"apps":{}}"""))
        assertEquals(2, notConfigured.apps.size) // nothing chosen yet → show everything

        val waiting = CatalogParser.applyControl(c, CatalogParser.parseControl(
            """{"autoPublish":false,"updatedAt":"x","apps":{}}"""))
        assertTrue(waiting.apps.isEmpty()) // new apps wait for approval
    }
}
