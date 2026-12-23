package build.servera.core.logs

import build.servera.core.logs.LogQuery.Suggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogQueryTest {
    private val v = LogQuery.Vocabulary(listOf("api", "worker"), { listOf("orderId", "level") }, { if (it == "orderId") listOf("7", "71") else emptyList() })

    @Test fun words() {
        assertEquals(listOf("a", "\"b c\"", "@level:\"x y\"", "-d"), LogQuery.tokens(" a \"b c\"  @level:\"x y\" -d"))
        assertEquals(listOf("time out", "timeouts", "ab"), LogQuery.words("ab OR \"time out\" -no @level:error -@a:b timeouts*").sortedByDescending { it.length })
        assertEquals("api", LogQuery.lastWord("x api"))
        assertEquals("@a:\"b c", LogQuery.lastWord("x @a:\"b c"))
    }

    @Test fun filters() {
        assertEquals("@path:\"a b\"", LogQuery.filter("path", "a b"))
        assertEquals("-@m:a*b", LogQuery.filter("m", "a\"\nb", not = true))
        assertEquals("@m:" + "a".repeat(80) + "*", LogQuery.filter("m", "a".repeat(90)))
        assertEquals("a @x:1 OR b @x:1", LogQuery.narrowed("a OR b", "@x:1"))
        assertEquals("a @x:1", LogQuery.narrowed("a @x:1", "@x:1"))
        assertEquals("@x:1", LogQuery.narrowed("", "@x:1"))
    }

    @Test fun aSearchIsTriedOnceItCanBeRead() {
        for (q in listOf("-", "@", "@level", "@level:", "\"open", "a @lev")) assertFalse(q, LogQuery.readable(q))
        assertTrue(LogQuery.readable("@level:err"))
        assertFalse("the beginning of a value it has", LogQuery.readable("@level:err", v))
        assertTrue(LogQuery.readable("@level:error", v) && LogQuery.readable("@orderId:7", v) && LogQuery.readable("@level:zzz", v))
    }

    @Test fun suggestions() {
        fun texts(q: String) = LogQuery.suggestions(q, v).map { it.text }
        assertEquals(listOf("@level:error", "@service:", "@level:", "@deployment:", "@replica:", "@orderId:"), texts(""))
        assertEquals(listOf("@level:"), texts("a @le"))
        assertEquals(listOf("-@level:error"), texts("-@level:e"))
        assertEquals(listOf("@orderId:71"), texts("@orderId:7"))
        assertEquals(listOf("@service:worker"), texts("wo"))
        assertEquals(emptyList<String>(), texts("w"))
        assertEquals(listOf("@level:", "@deployment:", "@replica:"), LogQuery.suggestions("a ", LogQuery.Vocabulary()).map { it.text })
        assertEquals("a @level:error ", LogQuery.taken("a @lev", Suggestion("@level:error", true)))
        assertEquals("a @level:", LogQuery.taken("a @lev", Suggestion("@level:", false)))
    }
}
