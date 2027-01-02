// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.nanomuse.plugins

import io.github.nanomuse.plugins.runtime.BridgeCall
import io.github.nanomuse.plugins.runtime.BridgeRequest
import io.github.nanomuse.plugins.runtime.PluginAssets
import io.github.nanomuse.plugins.runtime.PluginBridgeProtocol
import io.github.nanomuse.plugins.runtime.PluginRuntimeFeedback
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginBridgeContractTest {
    @Test fun courtAcceptsOnlyFinalScoresAndNumericHighlights() {
        val data = """{"outcome":"completed","level":3,"player":0,"mera":7,"best":4,"returns":1,"smashes":1,"corners":1,"point":1,"stroke":3,"side":1,"smash":1,"wonPoint":0}"""
        val accepted = PluginBridgeProtocol.decode(request("interaction.report", data)) as BridgeRequest.Accepted
        val report = (accepted.call as BridgeCall.Report).rally
        assertEquals(3, report?.level)
        for (invalid in listOf(JSONObject(data).put("coins", 10), JSONObject(data).put("level", "3"),
            JSONObject(data).put("mera", 6), JSONObject(data).put("wonPoint", 1))) {
            assertError("INVALID_PARAMS", request("interaction.report", invalid.toString()))
        }
    }

    @Test fun namedCapabilitiesUseExplicitParametersAndNoSaveNamespace() {
        assertCall(BridgeCall.Ready, "ready")
        assertCall(BridgeCall.GetSave, "storage.get")
        assertCall(BridgeCall.SetSave("example"), "storage.set", """{"value":"example"}""")
        assertCall(BridgeCall.RemoveSave, "storage.remove")
        assertCall(BridgeCall.ReadMood, "character.mood.read")
        assertCall(BridgeCall.Report(PluginRuntimeFeedback.COMPLETED), "interaction.report", """{"outcome":"completed"}""")
        assertCall(BridgeCall.Report(PluginRuntimeFeedback.ABANDONED), "interaction.report", """{"outcome":"abandoned"}""")
        assertError("INVALID_PARAMS", request("storage.get", """{"key":"progress"}"""))
        assertError("INVALID_PARAMS", request("interaction.report", """{"outcome":"completed","coins":1}"""))
        assertError("UNKNOWN_METHOD", request("unavailable.capability"))
    }

    @Test fun protocolRejectsWrongShapeVersionAndValuesAndEchoesValidRequestId() {
        assertError("UNSUPPORTED_VERSION", request("ready", version = "2"))
        assertError("UNSUPPORTED_VERSION", request("ready", version = "\"1\""))
        assertError("INVALID_PARAMS", request("ready", "[]"))
        assertError("INVALID_PARAMS", request("storage.set", """{"value":null}"""))
        assertError("INVALID_PARAMS", request("interaction.report", """{"outcome":"unknown"}"""))
        assertEquals(BridgeRequest.Rejected(null, "INVALID_REQUEST"), PluginBridgeProtocol.decode("not JSON"))
        assertEquals(BridgeRequest.Rejected(null, "INVALID_REQUEST"), PluginBridgeProtocol.decode(request("ready", id = "")))
    }

    @Test fun wireLimitCountsDecodedUtf8RatherThanCharactersOrEncodedJsonLength() {
        val limit = "\u00e9".repeat(32 * 1024)
        assertCall(BridgeCall.SetSave(limit), "storage.set", """{"value":${JSONObject.quote(limit)}}""")
        assertError("LIMIT_EXCEEDED", request("storage.set", """{"value":${JSONObject.quote(limit + "x")}}"""))
    }

    @Test fun repliesAndLifecycleEventsHaveDistinctCorrelatableShapes() {
        val saved = "quote: \" with backslash: \\"
        val ok = JSONObject(PluginBridgeProtocol.success("qa-1", saved))
        assertEquals("qa-1", ok.getString("id"))
        assertEquals(saved, ok.getString("result"))
        assertTrue(ok.getBoolean("ok"))
        assertTrue(JSONObject(PluginBridgeProtocol.success("qa-1")).isNull("result"))
        val denied = JSONObject(PluginBridgeProtocol.error("qa-1", "PERMISSION_DENIED"))
        assertFalse(denied.getBoolean("ok"))
        assertEquals("PERMISSION_DENIED", denied.getJSONObject("error").getString("code"))
        assertTrue(JSONObject(PluginBridgeProtocol.error(null, "INVALID_REQUEST")).has("id"))
        val pause = JSONObject(PluginBridgeProtocol.foregroundEvent(false))
        assertEquals("pause", pause.getString("event"))
        assertFalse(pause.has("id"))
        assertEquals("resume", JSONObject(PluginBridgeProtocol.foregroundEvent(true)).getString("event"))
    }

    @Test fun originAndResourcePolicyAllowOnlyTheCurrentLaunchAndListedStaticTypes() {
        val assets = PluginAssets("ui/index.html")
        val another = PluginAssets("ui/index.html")
        assertTrue(assets.isBridgeOrigin(assets.origin))
        assertFalse(assets.isBridgeOrigin(another.origin))
        assertEquals("text/html", assets.resolve(assets.entryUrl, "GET", mainFrame = true)?.mime)
        assertEquals("text/javascript", assets.resolve("${assets.origin}/ui/main.js", "GET", mainFrame = false)?.mime)
        assertNull(assets.resolve(another.entryUrl, "GET", mainFrame = true))
        assertNull(assets.resolve(assets.entryUrl, "POST", mainFrame = true))
        assertNull(assets.resolve(assets.entryUrl, "GET", mainFrame = false))
        assertNull(assets.resolve("${assets.origin}/manifest.json", "GET", mainFrame = false))
        assertNull(assets.resolve("${assets.origin}/ui/main.js?cache=1", "GET", mainFrame = false))
        assertNull(assets.resolve("${assets.origin}/movie.unknown", "GET", mainFrame = false))
    }

    private fun assertCall(call: BridgeCall, method: String, params: String = "{}") {
        assertEquals(BridgeRequest.Accepted("qa-1", call), PluginBridgeProtocol.decode(request(method, params)))
    }

    private fun assertError(code: String, request: String) {
        assertEquals(BridgeRequest.Rejected("qa-1", code), PluginBridgeProtocol.decode(request))
    }

    private fun request(method: String, params: String = "{}", version: String = "1", id: String = "qa-1") =
        """{"v":$version,"id":"$id","method":"$method","params":$params}"""
}
