package io.aoyuon.dsh.domain

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelBridgeTest {

    @Test
    fun `a provider group flattens into one choice per model`() {
        val raw = """{"groups":[{"id":"deepseek-official","name":"DeepSeek","models":[
            {"id":"deepseek-v4-pro","name":"DeepSeek-V4-Pro"},
            {"id":"deepseek-flash","name":"DeepSeek · V4.1-Flash"}]}]}"""
        val choices = ModelBridge.parseModelCatalog(raw)
        assertEquals(2, choices.size)
        assertEquals("deepseek-official", choices[0].provider)
        assertEquals("deepseek-v4-pro", choices[0].model)
        assertEquals("DeepSeek · DeepSeek-V4-Pro", choices[0].label)
    }

    @Test
    fun `broken json yields no catalog`() {
        assertEquals(emptyList<ModelChoice>(), ModelBridge.parseModelCatalog("{"))
    }

    @Test
    fun `a catalog without groups yields no choices`() {
        assertEquals(emptyList<ModelChoice>(), ModelBridge.parseModelCatalog("{}"))
    }

    @Test
    fun `a group without models is skipped`() {
        val raw = """{"groups":[{"id":"empty"},{"id":"p","models":[{"id":"m"}]}]}"""
        val choices = ModelBridge.parseModelCatalog(raw)
        assertEquals(1, choices.size)
        assertEquals("m", choices[0].model)
        assertEquals("m", choices[0].name)
    }
}

class PluginCatalogTest {

    @Test
    fun `entries carry the chinese title, the enabled flag and read-only`() {
        val raw = Json.parseToJsonElement(
            """[{"entryId":"include:llm","moduleName":"llm","enabled":true,
                 "meta":{"title":{"zh":"模型","en":"Models"}}},
                {"entryId":"core:x","moduleName":"x","enabled":false,"readOnlyReason":"core"}]""",
        )
        val entries = PluginCatalog.parsePluginEntries(raw)
        assertEquals(2, entries.size)
        assertEquals("模型", entries[0].title)
        assertTrue(entries[0].enabled)
        assertEquals("core:x", entries[1].id)
        assertFalse(entries[1].enabled)
        assertTrue(entries[1].readOnly)
    }

    @Test
    fun `a payload that is not an array yields nothing`() {
        assertEquals(emptyList<PluginEntry>(), PluginCatalog.parsePluginEntries(Json.parseToJsonElement("{}")))
    }

    @Test
    fun `an entry without an id is skipped`() {
        val entries = PluginCatalog.parsePluginEntries(
            Json.parseToJsonElement("""[{"moduleName":"x","enabled":true}]"""),
        )
        assertTrue(entries.isEmpty())
    }
}

class WorkspaceFilesTest {

    @Test
    fun `joinPath keeps the root bare`() {
        assertEquals("dsh", WorkspaceFiles.joinPath("", "dsh"))
        assertEquals("dsh", WorkspaceFiles.joinPath(".", "dsh"))
        assertEquals("dsh/notes", WorkspaceFiles.joinPath("dsh", "notes"))
    }
}
