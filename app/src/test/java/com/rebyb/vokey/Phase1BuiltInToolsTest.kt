package com.rebyb.vokey

import com.rebyb.vokey.ai.MathEvaluator
import com.rebyb.vokey.ai.NotesTodoEngine
import com.rebyb.vokey.ai.TodoPriority
import com.rebyb.vokey.ai.WebContentParser
import com.rebyb.vokey.speech.MarkdownSpeechFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1BuiltInToolsTest {

    @Test
    fun markdownSpeechFormatterConvertsMarkdownToCleanPlainText() {
        val md = """
            ### Daily **Summary**
            - Check [Weather Report](https://example.com/weather)
            - Run `get_weather` with *Delhi*
            > Note: __important__ item

            | City | Temp |
            | --- | --- |
            | Delhi | 30C |

            ```kotlin
            val x = 10
            ```
        """.trimIndent()

        val plain = MarkdownSpeechFormatter.toPlainSpeechText(md)
        assertFalse(plain.contains("**"))
        assertFalse(plain.contains("###"))
        assertFalse(plain.contains("```"))
        assertFalse(plain.contains("https://example.com/weather"))
        assertTrue(plain.contains("Daily Summary"))
        assertTrue(plain.contains("Check Weather Report"))
        assertTrue(plain.contains("get_weather"))
        assertTrue(plain.contains("Delhi, 30C"))
        assertTrue(plain.contains("val x = 10"))
    }

    @Test
    fun mathEvaluatorHandlesArithmeticFunctionsPercentAndErrors() {
        assertEquals("14", MathEvaluator.formatResult(MathEvaluator.evaluate("2 + 3 * 4").getOrThrow()))
        assertEquals("20", MathEvaluator.formatResult(MathEvaluator.evaluate("(2 + 3) * 4").getOrThrow()))
        assertEquals("20", MathEvaluator.formatResult(MathEvaluator.evaluate("sqrt(144) + 2^3").getOrThrow()))
        assertEquals("180", MathEvaluator.formatResult(MathEvaluator.evaluate("15% of 1200").getOrThrow()))
        assertEquals("1", MathEvaluator.formatResult(MathEvaluator.evaluate("sin(90)").getOrThrow()))
        assertTrue(MathEvaluator.evaluate("10 / 0").isFailure)
        assertTrue(MathEvaluator.evaluate("").isFailure)
    }

    @Test
    fun notesAndTodoEngineSupportsFullCrudAndFiltering() {
        val engine = NotesTodoEngine()

        // Notes CRUD
        val createdNote = engine.createNote("Shopping", "Buy milk and apples")
        assertNotNull(createdNote)
        assertEquals(1, engine.readNotes().size)
        assertEquals(1, engine.readNotes("milk").size)
        assertEquals(0, engine.readNotes("laptop").size)

        val updatedNote = engine.updateNote("Shopping", newContent = "Buy oat milk")
        assertEquals("Buy oat milk", updatedNote?.content)
        assertEquals("Buy oat milk", engine.readNotes("oat").first().content)

        assertNotNull(engine.deleteNote("Shopping"))
        assertTrue(engine.readNotes().isEmpty())
        assertNull(engine.deleteNote("Missing"))

        // Todo CRUD
        val t1 = engine.createTodo("Call Mom", TodoPriority.HIGH)!!
        val t2 = engine.createTodo("Pay bill", TodoPriority.NORMAL)!!
        assertEquals(2, engine.readTodos("all").size)
        assertEquals(2, engine.readTodos("pending").size)

        engine.toggleTodo(t1.id)
        assertEquals(1, engine.readTodos("done").size)
        assertEquals(1, engine.readTodos("pending").size)

        val updatedT2 = engine.updateTodo("Pay bill", newTitle = "Pay electricity bill", priority = TodoPriority.HIGH)
        assertEquals("Pay electricity bill", updatedT2?.title)
        assertEquals(TodoPriority.HIGH, updatedT2?.priority)

        assertEquals(1, engine.clearCompletedTodos())
        assertEquals(1, engine.readTodos("all").size)
        assertNotNull(engine.deleteTodo(t2.id))
        assertTrue(engine.readTodos("all").isEmpty())
    }

    @Test
    fun webContentParserExtractsTitleTextAndDuckDuckGoResults() {
        val pageHtml = """
            <html>
              <head><title>RebyB &amp; Vokey Docs</title><style>.x{color:red}</style></head>
              <body>
                <script>alert('ignore');</script>
                <h1>Hello Boss</h1>
                <p>Weather is &quot;sunny&quot; today.</p>
              </body>
            </html>
        """.trimIndent()

        assertEquals("RebyB & Vokey Docs", WebContentParser.extractTitle(pageHtml))
        val text = WebContentParser.stripHtmlToText(pageHtml, 1000)
        assertFalse(text.contains("alert"))
        assertFalse(text.contains("color:red"))
        assertTrue(text.contains("Hello Boss"))
        assertTrue(text.contains("Weather is \"sunny\" today."))

        val ddgHtml = """
            <div class="result">
              <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fnews&amp;rut=1">Top News</a>
              <a class="result__snippet">Latest update &amp; details.</a>
            </div>
        """.trimIndent()

        val hits = WebContentParser.parseDuckDuckGoHtml(ddgHtml, 5)
        assertEquals(1, hits.size)
        assertEquals("Top News", hits[0].title)
        assertEquals("https://example.com/news", hits[0].url)
        assertEquals("Latest update & details.", hits[0].snippet)
        assertEquals("Clear sky", WebContentParser.weatherCodeToDescription(0))
    }
}
