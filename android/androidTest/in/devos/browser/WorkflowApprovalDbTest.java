package in.devos.browser;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import in.devos.browser.automation.WorkflowEngine;
import in.devos.browser.storage.DevOsDb;
import in.devos.browser.ui.compose.WorkflowLiveExecutor;
import java.util.List;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Integration tests for DevOsDb v4 durable workflow approvals, single-use atomic claims,
 * and safe recovery of interrupted running records.
 */
@RunWith(AndroidJUnit4.class)
public class WorkflowApprovalDbTest {
    private Context ctx;
    private DevOsDb db;
    private boolean prevZeroHistory;

    @Before
    public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        prevZeroHistory = ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .getBoolean("no_history_tracking", true);
        ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .edit().putBoolean("no_history_tracking", false).commit();
        db = DevOsDb.get(ctx);
        db.clearPendingApprovals();
    }

    @After
    public void tearDown() {
        db.clearPendingApprovals();
        ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .edit().putBoolean("no_history_tracking", prevZeroHistory).commit();
    }

    @Test
    public void atomicClaimPreventsDuplicateAndRecoverySeparatesPhases() {
        long now = System.currentTimeMillis();
        DevOsDb.PendingApprovalRecord claimedStuck = new DevOsDb.PendingApprovalRecord(
            "rec-claimed", "Test WF", "CREATE_NOTE", "n", "", "", "", "needs approval",
            "pending", now, "tpl.download_note", "s2", 1, "{}", now + 60_000L);
        DevOsDb.PendingApprovalRecord executingStuck = new DevOsDb.PendingApprovalRecord(
            "rec-exec", "Test WF 2", "NOTIFY", "msg", "", "", "", "needs approval",
            "pending", now, "tpl.download_note", "s2", 1, "{}", now + 60_000L);

        db.savePendingApproval(claimedStuck);
        db.savePendingApproval(executingStuck);

        // Single-use claim succeeds once and rejects duplicate claim
        Assert.assertTrue(db.claimPendingApproval(
            "rec-claimed", "running", WorkflowEngine.ApprovalRecovery.PHASE_CLAIMED, "tok-1", now));
        Assert.assertFalse(db.claimPendingApproval(
            "rec-claimed", "running", WorkflowEngine.ApprovalRecovery.PHASE_CLAIMED, "tok-2", now));

        Assert.assertTrue(db.claimPendingApproval(
            "rec-exec", "running", WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING, "tok-3", now));

        // Phase updates return boolean and enforce attempt_token matching
        Assert.assertFalse(db.updatePendingApprovalPhase(
            "rec-claimed", "tok-wrong", WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING, "bad", now));
        Assert.assertFalse(db.finalizeAttempt(
            "rec-claimed", "tok-wrong", "completed", "bad", now));
        Assert.assertTrue(db.updatePendingApprovalPhase(
            "rec-claimed", "tok-1", WorkflowEngine.ApprovalRecovery.PHASE_CLAIMED, "ok", now));

        int recovered = WorkflowLiveExecutor.INSTANCE.recoverInterruptedApprovals(ctx);
        Assert.assertEquals(2, recovered);

        // Stale attempt cannot overwrite already-recovered row
        Assert.assertFalse(db.finalizeAttempt(
            "rec-exec", "tok-3", "completed", "late overwrite", now + 10));

        List<DevOsDb.PendingApprovalRecord> all = db.listAllApprovals(10);
        DevOsDb.PendingApprovalRecord gotClaimed = all.stream().filter(r -> "rec-claimed".equals(r.id)).findFirst().orElse(null);
        DevOsDb.PendingApprovalRecord gotExec = all.stream().filter(r -> "rec-exec".equals(r.id)).findFirst().orElse(null);

        Assert.assertNotNull(gotClaimed);
        Assert.assertEquals("interrupted", gotClaimed.status);
        Assert.assertNotNull(gotExec);
        Assert.assertEquals("outcome_unknown", gotExec.status);
        Assert.assertTrue(gotExec.outcomeNote.toLowerCase().contains("outcome unknown"));

        // Atomic finalizeAttemptAndSaveNext: wrong token must NOT insert next pending checkpoint
        DevOsDb.PendingApprovalRecord step1 = new DevOsDb.PendingApprovalRecord(
            "rec-tx-1", "TX WF", "REQUEST_APPROVAL", "step1", "", "", "", "needs approval",
            "pending", now, "tpl.download_note", "s2", 1, "{}", now + 60_000L);
        DevOsDb.PendingApprovalRecord step2 = new DevOsDb.PendingApprovalRecord(
            "rec-tx-2", "TX WF", "REQUEST_APPROVAL", "step2", "", "", "", "needs approval",
            "pending", now + 1, "tpl.download_note", "s3", 2, "{}", now + 60_000L);
        db.savePendingApproval(step1);
        Assert.assertTrue(db.claimPendingApproval(
            "rec-tx-1", "running", WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING, "tok-tx", now));
        Assert.assertFalse(db.finalizeAttemptAndSaveNext(
            "rec-tx-1", "tok-wrong", "completed", "bad", now + 5, step2));
        Assert.assertNull("Rejected tx must not insert step2",
            db.listPendingApprovals().stream().filter(r -> "rec-tx-2".equals(r.id)).findFirst().orElse(null));

        // Valid token atomically finalizes step1 AND inserts step2
        Assert.assertTrue(db.finalizeAttemptAndSaveNext(
            "rec-tx-1", "tok-tx", "completed", "done step1", now + 6, step2));
        Assert.assertNotNull("Committed tx must insert step2",
            db.listPendingApprovals().stream().filter(r -> "rec-tx-2".equals(r.id)).findFirst().orElse(null));
    }
}
