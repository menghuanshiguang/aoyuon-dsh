package io.aoyuon.dsh.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleTasksTest {

    @Test
    fun `items flatten to title, status and a readable timing`() {
        val raw = """{"items":[
            {"title":"每分钟提醒","status":"active","timing":{"kind":"every","every_seconds":60}},
            {"title":"明天开工","status":"inactive","timing":{"kind":"at","at":"2026-12-03T09:00:00+08:00"}}],
            "limit":20,"offset":0,"shown":2,"total":2}"""
        val tasks = ScheduleTasks.parseTasks(raw)
        assertEquals(2, tasks.size)
        assertEquals("每分钟提醒", tasks[0].title)
        assertEquals("active", tasks[0].status)
        assertEquals("每 60 秒", tasks[0].timing)
        assertEquals("定时 2026-12-03T09:00:00+08:00", tasks[1].timing)
    }

    @Test
    fun `a payload without items yields nothing`() {
        assertTrue(ScheduleTasks.parseTasks("{}").isEmpty())
    }

    @Test
    fun `an item without a title is skipped`() {
        assertTrue(ScheduleTasks.parseTasks("""{"items":[{"status":"active"}]}""").isEmpty())
    }

    @Test
    fun `unknown timing kinds fall back to the raw kind`() {
        val tasks = ScheduleTasks.parseTasks("""{"items":[{"title":"x","status":"active","timing":{"kind":"weekly","weekdays":["MO"],"time":"08:00"}}]}""")
        assertEquals("每周 ? 08:00", tasks[0].timing)
    }
}
