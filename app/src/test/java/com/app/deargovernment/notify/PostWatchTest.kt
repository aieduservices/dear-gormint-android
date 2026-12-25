package com.app.deargovernment.notify

import com.app.deargovernment.notify.PostWatch.Agent
import com.app.deargovernment.notify.PostWatch.Item
import com.app.deargovernment.notify.PostWatch.Last
import com.app.deargovernment.notify.PostWatch.Seen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PostWatchTest {
    private val id = "abc123XYZ"
    private val seen = Seen(comments = 2, status = "open", agentAt = 100, updatedAt = 1_000)

    private fun item(
        comments: Int = 2,
        status: String = "open",
        updatedAt: Long = 1_000,
        last: Last? = Last("Asha", "Old comment", agent = false),
        agent: Agent? = Agent("new", 100),
    ) = Item(id, "Broken streetlight on MG Road", status, comments, updatedAt, last, agent)

    @Test
    fun firstLookOnlySetsTheBaseline() {
        assertNull(PostWatch.diff(null, item(comments = 9, status = "resolved")))
    }

    @Test
    fun nothingNewMeansNoNotification() {
        assertNull(PostWatch.diff(seen, item()))
    }

    @Test
    fun newCommentShowsWhoAndWhat() {
        val u = PostWatch.diff(seen, item(comments = 3, updatedAt = 2_000, last = Last("Ravi", "Still not fixed  today", false)))!!
        assertEquals("New comment on “Broken streetlight on MG Road”", u.title)
        assertEquals(listOf("Ravi: Still not fixed today"), u.lines)
        assertEquals(id, u.id)
    }

    @Test
    fun severalNewCommentsAreCountedAndLongTextIsShortened() {
        val long = "x".repeat(200)
        val u = PostWatch.diff(seen, item(comments = 5, updatedAt = 2_000, last = Last("", long, false)))!!
        assertTrue(u.title.startsWith("3 new comments on"))
        assertTrue(u.lines.single().startsWith("Someone: "))
        assertTrue(u.lines.single().endsWith("…"))
        assertTrue(u.lines.single().length <= "Someone: ".length + 80)
    }

    @Test
    fun assistantAskingIsTheHeadlineAndItsCommentIsNotRepeated() {
        val u = PostWatch.diff(
            seen,
            item(comments = 3, updatedAt = 2_000, last = Last("Dear Gormint Assistant", "Where exactly is it?", true), agent = Agent("asking", 2_000)),
        )!!
        assertEquals("Assistant needs more details on your post", u.title)
        assertEquals(1, u.lines.size)
    }

    @Test
    fun draftReadyIsTheHeadline() {
        val u = PostWatch.diff(
            seen,
            item(comments = 3, updatedAt = 2_000, last = Last("Dear Gormint Assistant", "Here is an email", true), agent = Agent("drafted", 2_000)),
        )!!
        assertEquals("Email draft ready to send", u.title)
    }

    @Test
    fun assistantStepPlusOtherCommentsMentionsBoth() {
        val u = PostWatch.diff(
            seen,
            item(comments = 4, updatedAt = 2_000, last = Last("Dear Gormint Assistant", "Here is an email", true), agent = Agent("drafted", 2_000)),
        )!!
        assertEquals("Email draft ready to send", u.title)
        assertTrue(u.lines.any { it.startsWith("2 new comments") })
    }

    @Test
    fun otherAgentStatesAloneDoNotNotify() {
        assertNull(PostWatch.diff(seen, item(updatedAt = 2_000, agent = Agent("sent", 2_000))))
    }

    @Test
    fun statusChangeNotifies() {
        val u = PostWatch.diff(seen, item(status = "in_progress", updatedAt = 2_000))!!
        assertEquals("Status changed on “Broken streetlight on MG Road”", u.title)
        assertEquals(listOf("Status changed to in progress"), u.lines)
    }

    @Test
    fun unknownSeenStatusNeverNotifiesAStatusChange() {
        assertNull(PostWatch.diff(seen.copy(status = ""), item(status = "resolved", updatedAt = 2_000)))
    }

    @Test
    fun commentAndStatusMakeOneNotification() {
        val u = PostWatch.diff(seen, item(comments = 3, status = "resolved", updatedAt = 2_000, last = Last("Ravi", "Fixed!", false)))!!
        assertTrue(u.title.startsWith("New comment"))
        assertEquals(listOf("Ravi: Fixed!", "Status changed to resolved"), u.lines)
    }

    @Test
    fun deletedCommentsDoNotNotify() {
        assertNull(PostWatch.diff(seen, item(comments = 1, updatedAt = 2_000)))
    }

    @Test
    fun sameChangeIsNotNotifiedTwice() {
        val changed = item(comments = 3, status = "resolved", updatedAt = 2_000, agent = Agent("drafted", 1_900))
        val first = PostWatch.diff(seen, changed)
        val after = PostWatch.seenOf(changed, seen)
        assertTrue(first != null)
        assertNull(PostWatch.diff(after, changed))
    }

    @Test
    fun olderPageStateDoesNotUndoWhatWasNotified() {
        val changed = item(comments = 3, updatedAt = 2_000, agent = Agent("asking", 2_000))
        val notified = PostWatch.seenOf(changed, seen)
        val stored = PostWatch.Watch(listOf(id), mapOf(id to notified))
        // The page still reports the state from before the change (it has not been opened since).
        val page = PostWatch.Watch(listOf(id), mapOf(id to seen))
        val merged = PostWatch.merge(stored, page)
        assertEquals(notified, merged.seen[id])
        assertNull(PostWatch.diff(merged.seen[id], changed))
    }

    @Test
    fun newerPageStateWins() {
        val stored = PostWatch.Watch(listOf(id), mapOf(id to seen))
        val read = Seen(comments = 7, status = "resolved", agentAt = 3_000, updatedAt = 3_000)
        val merged = PostWatch.merge(stored, PostWatch.Watch(listOf(id), mapOf(id to read), "hi"))
        assertEquals(read, merged.seen[id])
        assertEquals("hi", merged.lang)
    }

    @Test
    fun unfollowedPostsAreDropped() {
        val stored = PostWatch.Watch(listOf(id, "other-post-1"), mapOf(id to seen, "other-post-1" to seen))
        val merged = PostWatch.merge(stored, PostWatch.Watch(listOf("other-post-1"), emptyMap()))
        assertEquals(listOf("other-post-1"), merged.ids)
        assertEquals(setOf("other-post-1"), merged.seen.keys)
    }

    @Test
    fun watchJsonIsValidatedAndCapped() {
        val ids = (1..60).joinToString(",") { "\"post-$it-abc\"" }
        val w = PostWatch.parseWatch(
            """{"ids":["ok-id-1","bad id","x","../../etc",$ids],"seen":{"ok-id-1":{"comments":3,"status":"open","agentAt":5,"updatedAt":9}},"lang":"hi"}""",
        )!!
        assertEquals(PostWatch.MAX_IDS, w.ids.size)
        assertEquals("ok-id-1", w.ids.first())
        assertTrue(w.ids.none { it == "bad id" || it == "x" || it == "../../etc" })
        assertEquals(Seen(3, "open", 5, 9), w.seen["ok-id-1"])
        assertEquals("hi", w.lang)
        assertNull(PostWatch.parseWatch("not json"))
        assertEquals(emptyList<String>(), PostWatch.parseWatch("""{"ids":[]}""")!!.ids)
    }

    @Test
    fun storedStateRoundTrips() {
        val w = PostWatch.Watch(listOf(id), mapOf(id to seen), "en")
        assertEquals(w, PostWatch.decode(PostWatch.encode(w)))
    }

    @Test
    fun digestIsParsed() {
        val items = PostWatch.parseDigest(
            """{"items":[{"id":"$id","title":"T","status":"open","up":3,"comments":4,"followers":2,"at":1,"updatedAt":50,
               "last":{"id":"c1","at":49,"name":"Asha","text":"hi","agent":false},"agent":{"state":"asking","at":48}},
               {"id":"bad id"},{"id":"no-last-1","title":"U","status":"open","comments":0,"updatedAt":5,"last":null,"agent":null}]}""",
        )
        assertEquals(2, items.size)
        assertEquals(Item(id, "T", "open", 4, 50, Last("Asha", "hi", false), Agent("asking", 48)), items[0])
        assertNull(items[1].last)
        assertNull(items[1].agent)
        assertEquals(emptyList<Item>(), PostWatch.parseDigest("oops"))
    }

    @Test
    fun notificationIdsAreStableAndApart() {
        assertEquals(PostWatch.notificationId(id), PostWatch.notificationId(id))
        assertNotEquals(PostWatch.notificationId(id), PostWatch.notificationId("abc123XYZ2"))
        assertTrue(PostWatch.notificationId(id) >= 0x40000000)
        assertEquals("https://deargormint.com/next#/i/$id", PostWatch.postUrl(id))
    }
}
