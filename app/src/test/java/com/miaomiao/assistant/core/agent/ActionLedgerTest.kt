package com.miaomiao.assistant.core.agent

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class ActionLedgerTest {
    private fun withFile(test: (File) -> Unit) {
        val dir = Files.createTempDirectory("action-ledger").toFile()
        try { test(File(dir, "ledger.jsonl")) } finally { dir.deleteRecursively() }
    }
    @Test fun interruptedDispatchBecomesUnknownAndCannotReplayAfterRestart() = withFile { file ->
        val first = ActionLedger(file)
        val ticket = first.begin("reply", "private:1", "incoming-1|hello", 1000)!!
        assertEquals(ActionLedger.State.DISPATCHING, first.snapshot().single().state)
        val restarted = ActionLedger(file)
        assertEquals(ticket.id, restarted.snapshot().single().id)
        assertEquals(ActionLedger.State.UNKNOWN, restarted.snapshot().single().state)
        assertNull(restarted.begin("reply", "private:1", "incoming-1|hello", 999_999))
        assertNotNull(restarted.begin("reply", "private:1", "incoming-2|hello", 999_999))
    }
    @Test fun repeatedProposalAndClockRollbackCannotDispatchTwice() = withFile { file ->
        val ledger = ActionLedger(file)
        val ticket = ledger.begin("forward", "group:2", "payload", 10_000)!!
        ledger.finish(ticket.id, ActionLedger.State.ACCEPTED, "51")
        repeat(3) { assertNull(ledger.begin("forward", "group:2", "payload", 10_500)) }
        assertNull(ledger.begin("forward", "group:2", "payload", 5000))
        assertNotNull(ledger.begin("forward", "group:2", "payload", 310_001))
    }
    @Test fun acceptanceRequiresMessageIdAndUiClickRemainsUnknown() = withFile { file ->
        val ledger = ActionLedger(file)
        val ticket = ledger.begin("ui_reply", "private:1", "turn-1", 1000)!!
        try { ledger.finish(ticket.id, ActionLedger.State.ACCEPTED); fail("missing receipt") } catch (_: IllegalArgumentException) { }
        ledger.finish(ticket.id, ActionLedger.State.UNKNOWN)
        assertEquals("", ActionLedger(file).snapshot().single().messageId)
        assertEquals(ActionLedger.State.UNKNOWN, ActionLedger(file).snapshot().single().state)
    }
    @Test fun backupRecoversInterruptedAtomicReplacementAndIgnoresIncompleteTemp() = withFile { file ->
        val ledger = ActionLedger(file)
        ledger.begin("send", "private:1", "payload", 1000)
        assertTrue(file.renameTo(File(file.path + ".bak")))
        File(file.path + ".tmp").writeText("incomplete")
        assertEquals(ActionLedger.State.UNKNOWN, ActionLedger(file).snapshot().single().state)
        assertTrue(file.readText().contains("UNKNOWN"))
    }
    @Test fun corruptLedgerFailsClosedAndPreservesEvidence() = withFile { file ->
        file.writeText("broken original evidence")
        try { ActionLedger(file); fail("must reject corruption") } catch (_: Exception) { }
        assertEquals("broken original evidence", file.readText())
    }
    @Test fun journalRetainsHashesWithoutMessageBodies() = withFile { file ->
        ActionLedger(file).begin("send", "private:1", "private-message-body", 1000)
        assertFalse(file.readText().contains("private-message-body"))
    }
    @Test fun regeneratedTextCannotReplayAnUncertainIncomingTurn() = withFile { file ->
        val ledger = ActionLedger(file)
        val ticket = ledger.begin("reply", "private:1", "first answer", 1000, "incoming-7")!!
        ledger.finish(ticket.id, ActionLedger.State.UNKNOWN)
        val restarted = ActionLedger(file)
        assertTrue(restarted.hasIntent("reply", "private:1", "incoming-7"))
        assertNull(restarted.begin("reply", "private:1", "different answer", 999_999, "incoming-7"))
        assertNotNull(restarted.begin("reply", "private:1", "first answer", 999_999, "incoming-8"))
    }
    @Test fun archiveAllowsLongRunsWithoutDiscardingUnknownEvidence() = withFile { file ->
        val ledger = ActionLedger(file, capacity = 2)
        repeat(8) { i ->
            val ticket = ledger.begin("reply", "private:1", "payload-$i", 1000L + i, "incoming-$i")!!
            ledger.finish(ticket.id, ActionLedger.State.UNKNOWN)
        }
        val restarted = ActionLedger(file, capacity = 2)
        assertEquals(2, restarted.snapshot().size)
        assertEquals(8, restarted.snapshot(includeArchive = true).size)
        assertTrue(restarted.hasIntent("reply", "private:1", "incoming-0"))
        assertNull(restarted.begin("reply", "private:1", "changed answer", 999_999, "incoming-0"))
    }
    @Test fun definiteFailureCanRetryTheSameIntentWithoutReplayingUnknownSends() = withFile { file ->
        val ledger = ActionLedger(file)
        val ticket = ledger.begin("reply", "private:1", "answer", 1000, "incoming-1")!!
        ledger.finish(ticket.id, ActionLedger.State.FAILED)
        assertFalse(ledger.hasIntent("reply", "private:1", "incoming-1"))
        assertNotNull(ledger.begin("reply", "private:1", "answer", 1001, "incoming-1"))
    }
}
