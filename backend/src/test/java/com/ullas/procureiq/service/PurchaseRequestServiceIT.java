package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.ApprovalLevel;
import com.ullas.procureiq.domain.RequestStatus;
import com.ullas.procureiq.repo.PurchaseRequestRepository;
import com.ullas.procureiq.security.Actor;
import com.ullas.procureiq.security.Role;
import com.ullas.procureiq.service.PurchaseRequestService.ActionCommand;
import com.ullas.procureiq.service.PurchaseRequestService.CreateCommand;
import com.ullas.procureiq.service.PurchaseRequestService.CreateResult;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs against the real Spring context and H2, with no test-managed transaction, so commits are real. */
@SpringBootTest
class PurchaseRequestServiceIT {

    static final String CHAIRS = "Need 40 office chairs for Pune within 3 weeks, around 12k each"; // 4.8L -> MANAGER
    static final String PENS = "20 pens for the Chennai office next week at 50 each";              // 1000 -> AUTO
    static final String LAPTOPS = "Need 25 laptops for Bangalore in 4 weeks, budget 20 lakh";      // 20L -> FINANCE

    static final Actor ASHA = new Actor("asha", Role.REQUESTER);
    static final Actor PRIYA = new Actor("priya", Role.MANAGER);
    static final Actor RAVI = new Actor("ravi", Role.FINANCE);
    static final Actor BALA = new Actor("bala", Role.BUYER);
    static final Actor AGENT = new Actor("claude", Role.AGENT);

    @Autowired
    PurchaseRequestService service;

    @Autowired
    PurchaseRequestRepository requests;

    private PurchaseRequestView createPending() {
        return service.create(new CreateCommand(CHAIRS, ASHA, null, null, null, false)).request();
    }

    @Test
    void createsPendingManagerRequestWithSupplierAndAudit() {
        PurchaseRequestView r = createPending();

        assertThat(r.status()).isEqualTo(RequestStatus.PENDING_APPROVAL);
        assertThat(r.approvalLevel()).isEqualTo(ApprovalLevel.MANAGER);
        assertThat(r.totalAmount()).isEqualByComparingTo("480000");
        assertThat(r.supplierName()).isNotBlank();
        assertThat(service.audit(r.id())).hasSize(1);
    }

    @Test
    void smallRequestIsAutoApprovedInTheSameTransaction() {
        PurchaseRequestView r = service.create(new CreateCommand(PENS, RAVI, null, null, null, false)).request();

        assertThat(r.approvalLevel()).isEqualTo(ApprovalLevel.AUTO);
        assertThat(r.status()).isEqualTo(RequestStatus.APPROVED);
        List<AuditEventView> audit = service.audit(r.id());
        assertThat(audit).extracting(AuditEventView::toStatus)
                .containsExactly(RequestStatus.PENDING_APPROVAL, RequestStatus.APPROVED);
        assertThat(audit.get(1).actor()).isEqualTo(PurchaseRequestService.POLICY_ACTOR);
    }

    @Test
    void sameIdempotencyKeyReturnsTheOriginalRequest() {
        String key = UUID.randomUUID().toString();
        CreateResult first = service.create(new CreateCommand(CHAIRS, ASHA, null, null, key, false));
        CreateResult second = service.create(new CreateCommand(CHAIRS, ASHA, null, null, key, false));

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.request().id()).isEqualTo(first.request().id());
    }

    @Test
    void concurrentCreatesWithSameKeyInsertOnlyOnce() throws Exception {
        String key = UUID.randomUUID().toString();
        long before = requests.count();

        List<CreateResult> results = runConcurrently(8,
                () -> service.create(new CreateCommand(CHAIRS, ASHA, null, null, key, false)));

        assertThat(requests.count()).isEqualTo(before + 1);
        assertThat(results).extracting(r -> r.request().id()).containsOnly(results.get(0).request().id());
        assertThat(results).filteredOn(r -> !r.replayed()).hasSize(1);
    }

    @Test
    void concurrentApprovalsOnlyOneWins() throws Exception {
        PurchaseRequestView r = createPending();
        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<PurchaseRequestView>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            Actor actor = new Actor("manager-" + i, Role.MANAGER);
            futures.add(pool.submit(() -> {
                start.await();
                return service.approve(r.id(), new ActionCommand(actor, null, r.version()));
            }));
        }
        start.countDown();

        int ok = 0;
        int conflicts = 0;
        for (Future<PurchaseRequestView> f : futures) {
            try {
                f.get();
                ok++;
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOfAny(StaleVersionException.class,
                        ObjectOptimisticLockingFailureException.class, IllegalStateException.class);
                conflicts++;
            }
        }
        pool.shutdown();

        assertThat(ok).isEqualTo(1);
        assertThat(conflicts).isEqualTo(threads - 1);
        assertThat(service.get(r.id()).status()).isEqualTo(RequestStatus.APPROVED);
        assertThat(service.audit(r.id())).hasSize(2); // created + exactly one approval
    }

    @Test
    void staleExpectedVersionIsRejected() {
        PurchaseRequestView r = createPending();
        PurchaseRequestView approved = service.approve(r.id(), new ActionCommand(PRIYA, "ok", r.version()));
        assertThat(approved.version()).isGreaterThan(r.version());

        assertThatThrownBy(() -> service.issuePo(r.id(), new ActionCommand(BALA, null, r.version())))
                .isInstanceOf(StaleVersionException.class);

        PurchaseRequestView po = service.issuePo(r.id(), new ActionCommand(BALA, "PO-1", approved.version()));
        assertThat(po.status()).isEqualTo(RequestStatus.PO_ISSUED);
    }

    @Test
    void illegalTransitionIsRejectedAndNotAudited() {
        PurchaseRequestView r = createPending();
        assertThatThrownBy(() -> service.issuePo(r.id(), new ActionCommand(BALA, null, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(service.audit(r.id())).hasSize(1);
    }

    @Test
    void incompleteTextIsRejected() {
        assertThatThrownBy(() -> service.create(new CreateCommand("please help", ASHA, null, null, null, false)))
                .isInstanceOf(IncompleteIntakeException.class);
    }

    // ---- roles -------------------------------------------------------------------------------

    @Test
    void managerGets403OnAFinanceLevelRequestAndFinanceCanApprove() {
        PurchaseRequestView r = service.create(new CreateCommand(LAPTOPS, ASHA, null, null, null, false)).request();
        assertThat(r.approvalLevel()).isEqualTo(ApprovalLevel.FINANCE);

        assertThatThrownBy(() -> service.approve(r.id(), new ActionCommand(PRIYA, null, r.version())))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("only FINANCE");
        assertThatThrownBy(() -> service.reject(r.id(), new ActionCommand(PRIYA, null, r.version())))
                .isInstanceOf(AccessDeniedException.class);
        assertThat(service.audit(r.id())).hasSize(1); // refused actions leave no trace in the workflow

        assertThat(service.approve(r.id(), new ActionCommand(RAVI, null, r.version())).status())
                .isEqualTo(RequestStatus.APPROVED);
    }

    @Test
    void nobodyMayApproveTheirOwnRequest() {
        PurchaseRequestView own = service.create(new CreateCommand(CHAIRS, PRIYA, null, null, null, false)).request();
        assertThatThrownBy(() -> service.approve(own.id(), new ActionCommand(PRIYA, null, null)))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("own request");
        // Finance outranks the requester, but it is still their own request.
        PurchaseRequestView ravis = service.create(new CreateCommand(CHAIRS, RAVI, null, null, null, false)).request();
        assertThatThrownBy(() -> service.approve(ravis.id(), new ActionCommand(RAVI, null, null)))
                .isInstanceOf(AccessDeniedException.class);
        // Someone else with the right role can.
        assertThat(service.approve(own.id(), new ActionCommand(RAVI, null, null)).status()).isEqualTo(RequestStatus.APPROVED);
    }

    @Test
    void onlyABuyerIssuesPurchaseOrdersAndAgentsNeverDecide() {
        PurchaseRequestView r = createPending();
        assertThatThrownBy(() -> service.approve(r.id(), new ActionCommand(AGENT, null, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.approve(r.id(), new ActionCommand(BALA, null, null)))
                .isInstanceOf(AccessDeniedException.class);
        PurchaseRequestView approved = service.approve(r.id(), new ActionCommand(PRIYA, null, null));
        assertThatThrownBy(() -> service.issuePo(r.id(), new ActionCommand(PRIYA, null, approved.version())))
                .isInstanceOf(AccessDeniedException.class).hasMessageContaining("only BUYER");
        assertThat(service.issuePo(r.id(), new ActionCommand(BALA, null, approved.version())).status())
                .isEqualTo(RequestStatus.PO_ISSUED);
    }

    @Test
    void agentRaisesRequestsForSomeoneAndOthersCannot() {
        PurchaseRequestView forAsha = service.create(new CreateCommand(CHAIRS, AGENT, "asha", null, null, false)).request();
        assertThat(forAsha.requester()).isEqualTo("asha");
        assertThat(service.audit(forAsha.id()).get(0).actor()).isEqualTo("claude for asha");

        // A person can't raise a request in someone else's name: the field is ignored.
        PurchaseRequestView own = service.create(new CreateCommand(CHAIRS, PRIYA, "asha", null, null, false)).request();
        assertThat(own.requester()).isEqualTo("priya");
    }

    @Test
    void unknownRequestIs404() {
        assertThatThrownBy(() -> service.get(999_999L)).isInstanceOf(NotFoundException.class);
    }

    private static <T> List<T> runConcurrently(int threads, Callable<T> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return task.call();
            }));
        }
        start.countDown();
        List<T> results = new ArrayList<>();
        for (Future<T> f : futures) {
            results.add(f.get());
        }
        pool.shutdown();
        return results;
    }
}
