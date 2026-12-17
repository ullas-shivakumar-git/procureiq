package com.ullas.procureiq.service;

import com.ullas.procureiq.ai.ExtractedIntake;
import com.ullas.procureiq.ai.IntakeExtractionService;
import com.ullas.procureiq.domain.AuditEvent;
import com.ullas.procureiq.domain.ApprovalLevel;
import com.ullas.procureiq.domain.PurchaseRequest;
import com.ullas.procureiq.domain.RequestStatus;
import com.ullas.procureiq.domain.Supplier;
import com.ullas.procureiq.repo.AuditEventRepository;
import com.ullas.procureiq.repo.PurchaseRequestRepository;
import com.ullas.procureiq.repo.SupplierRepository;
import com.ullas.procureiq.security.Actor;
import com.ullas.procureiq.security.Role;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

/**
 * Intake -> purchase request -> approval workflow.
 *
 * <p>Transactions: the LLM call in create() runs before the transaction opens, so a 10-second model
 * call never holds a DB connection. Status changes and their audit rows commit together or not at all.
 */
@Service
public class PurchaseRequestService {

    public static final String POLICY_ACTOR = "policy-engine";

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(PurchaseRequestService.class);

    /**
     * @param actor      who is calling, from the token
     * @param onBehalfOf only honoured for an AGENT token: the employee the agent raises the request for.
     *                   Anyone else always raises requests as themselves.
     */
    public record CreateCommand(String text, Actor actor, String onBehalfOf, Long supplierId, String idempotencyKey,
                                boolean forceRules) {

        /** The request's owner: the employee an agent named, otherwise the caller. */
        String requester() {
            return actor.is(Role.AGENT) && onBehalfOf != null && !onBehalfOf.isBlank() ? onBehalfOf.strip() : actor.name();
        }

        /** Who the audit trail says created it: "claude for asha" when an agent acted for someone. */
        String auditActor() {
            String requester = requester();
            return requester.equals(actor.name()) ? requester : actor.name() + " for " + requester;
        }
    }

    public record ActionCommand(Actor actor, String note, Long expectedVersion) {
    }

    /** @param replayed true when an earlier request with the same Idempotency-Key was returned */
    public record CreateResult(PurchaseRequestView request, boolean replayed) {
    }

    private final IntakeExtractionService extraction;
    private final SupplierRecommender recommender;
    private final PolicyEngine policy;
    private final PurchaseRequestRepository requests;
    private final SupplierRepository suppliers;
    private final AuditEventRepository audits;
    private final TransactionTemplate tx;
    private final Clock clock;

    public PurchaseRequestService(IntakeExtractionService extraction, SupplierRecommender recommender,
                                  PolicyEngine policy, PurchaseRequestRepository requests,
                                  SupplierRepository suppliers, AuditEventRepository audits,
                                  PlatformTransactionManager txManager, Clock clock) {
        this.extraction = extraction;
        this.recommender = recommender;
        this.policy = policy;
        this.requests = requests;
        this.suppliers = suppliers;
        this.audits = audits;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    // ---- intake ---------------------------------------------------------------------------

    /** Not @Transactional: the LLM call must not hold a DB connection. Repository reads run in their own short transactions. */
    public IntakePreview preview(String text, boolean forceRules) {
        ExtractedIntake intake = extraction.extract(text, forceRules);
        LocalDate today = LocalDate.now(clock);
        List<SupplierRecommendation> ranked = recommender.recommend(
                intake.category(), statedUnitPrice(intake), intake.neededBy(), today, 3);
        PolicyResult result = null;
        if (intake.isActionable()) {
            Supplier top = ranked.isEmpty() ? null : suppliers.findById(ranked.get(0).supplierId()).orElse(null);
            result = policy.evaluate(intake, top, today);
        }
        return new IntakePreview(intake, intake.missingFields(), intake.isActionable(), ranked, result);
    }

    /**
     * Idempotent create. A repeat with the same key returns the original request. Two concurrent
     * first attempts both pass the lookup; the unique constraint on idempotency_key lets exactly one
     * insert win, and the loser re-reads the winner's row.
     *
     * <p>TransactionTemplate is used here, not @Transactional: the constraint violation has to be
     * caught outside the failed transaction, and calling a @Transactional method on this same
     * object would bypass the Spring proxy (the self-invocation pitfall).
     */
    public CreateResult create(CreateCommand cmd) {
        String key = cmd.idempotencyKey() == null || cmd.idempotencyKey().isBlank() ? null : cmd.idempotencyKey().strip();
        if (key != null) {
            var existing = findByKey(key);
            if (existing != null) {
                log.info("Idempotent replay: key {} already created request #{}; returning it", key, existing.id());
                return new CreateResult(existing, true);
            }
        }

        ExtractedIntake intake = extraction.extract(cmd.text(), cmd.forceRules());
        if (!intake.isActionable()) {
            throw new IncompleteIntakeException(intake.missingFields());
        }

        try {
            return new CreateResult(tx.execute(status -> insert(cmd, key, intake)), false);
        } catch (DataIntegrityViolationException e) {
            if (key != null) {
                var winner = findByKey(key);
                if (winner != null) {
                    log.info("Idempotency race on key {}: another thread created request #{}; returning it", key, winner.id());
                    return new CreateResult(winner, true);
                }
            }
            throw e;
        }
    }

    private PurchaseRequestView findByKey(String key) {
        return tx.execute(status -> requests.findByIdempotencyKey(key).map(PurchaseRequestView::from).orElse(null));
    }

    private PurchaseRequestView insert(CreateCommand cmd, String key, ExtractedIntake intake) {
        LocalDate today = LocalDate.now(clock);
        Supplier supplier = chooseSupplier(cmd.supplierId(), intake, today);
        PolicyResult result = policy.evaluate(intake, supplier, today);
        if (result.totalAmount() == null || result.unitPrice() == null) {
            throw new IllegalArgumentException("Cannot price this request: no budget stated and no supplier in "
                    + intake.category());
        }

        String item = intake.itemDescription() == null ? intake.category().name().toLowerCase().replace('_', ' ')
                : intake.itemDescription();
        String requester = cmd.requester();
        PurchaseRequest request = new PurchaseRequest(key, cmd.text(), item, intake.category(), intake.quantity(),
                result.unitPrice(), result.totalAmount(), intake.neededBy(), intake.location(), requester,
                result.approvalLevel(), supplier, result.riskFlags(), intake.source());
        requests.saveAndFlush(request); // flush now so a duplicate key fails inside this transaction

        audits.save(new AuditEvent(request.getId(), null, RequestStatus.PENDING_APPROVAL, cmd.auditActor(),
                "Created from free text (%s extraction). %s".formatted(intake.source(), result.reasons().get(0))));
        log.info("Created request #{} for {}: {} x {} = {}, route {}, supplier {}, flags {}",
                request.getId(), requester, request.getQuantity(), item, Inr.format(result.totalAmount()),
                result.approvalLevel(), supplier == null ? "none" : supplier.getName(), result.riskFlags());

        if (result.approvalLevel() == ApprovalLevel.AUTO) {
            RequestStatus from = request.transitionTo(RequestStatus.APPROVED);
            requests.flush();
            audits.save(new AuditEvent(request.getId(), from, RequestStatus.APPROVED, POLICY_ACTOR,
                    result.reasons().get(0)));
            log.info("Request #{} auto-approved by {}: {}", request.getId(), POLICY_ACTOR, result.reasons().get(0));
        }
        return PurchaseRequestView.from(request);
    }

    private Supplier chooseSupplier(Long supplierId, ExtractedIntake intake, LocalDate today) {
        if (supplierId != null) {
            Supplier chosen = suppliers.findById(supplierId)
                    .orElseThrow(() -> new NotFoundException("Supplier " + supplierId + " not found"));
            if (chosen.getCategory() != intake.category()) {
                throw new IllegalArgumentException("Supplier %s sells %s, but the request is %s"
                        .formatted(chosen.getName(), chosen.getCategory(), intake.category()));
            }
            return chosen;
        }
        List<SupplierRecommendation> ranked = recommender.recommend(
                intake.category(), statedUnitPrice(intake), intake.neededBy(), today, 1);
        return ranked.isEmpty() ? null : suppliers.findById(ranked.get(0).supplierId()).orElse(null);
    }

    static BigDecimal statedUnitPrice(ExtractedIntake intake) {
        if (intake.unitPrice() != null) {
            return intake.unitPrice();
        }
        if (intake.totalBudget() != null && intake.quantity() != null && intake.quantity() > 0) {
            return intake.totalBudget().divide(BigDecimal.valueOf(intake.quantity()), 2, RoundingMode.HALF_UP);
        }
        return null;
    }

    // ---- workflow -------------------------------------------------------------------------

    @Transactional
    public PurchaseRequestView approve(Long id, ActionCommand cmd) {
        return transition(id, RequestStatus.APPROVED, cmd);
    }

    @Transactional
    public PurchaseRequestView reject(Long id, ActionCommand cmd) {
        return transition(id, RequestStatus.REJECTED, cmd);
    }

    @Transactional
    public PurchaseRequestView issuePo(Long id, ActionCommand cmd) {
        return transition(id, RequestStatus.PO_ISSUED, cmd);
    }

    /**
     * Two layers of concurrency control:
     * 1. expectedVersion: the client says which version it looked at. A mismatch is a fast 409.
     * 2. @Version: if two transactions pass step 1 at the same moment, both issue
     *    "update ... where id=? and version=?". Only one matches a row; Hibernate turns the other's
     *    zero-row update into ObjectOptimisticLockingFailureException, also a 409.
     */
    private PurchaseRequestView transition(Long id, RequestStatus to, ActionCommand cmd) {
        PurchaseRequest request = requests.findWithSupplierById(id)
                .orElseThrow(() -> new NotFoundException("Purchase request " + id + " not found"));
        authorize(request, to, cmd.actor());
        String actor = cmd.actor().name();
        if (cmd.expectedVersion() != null && cmd.expectedVersion() != request.getVersion()) {
            log.warn("Request #{}: {} acted on stale version {} (current {}) -> 409", id, actor,
                    cmd.expectedVersion(), request.getVersion());
            throw new StaleVersionException(id, cmd.expectedVersion(), request.getVersion());
        }
        long oldVersion = request.getVersion();
        RequestStatus from = request.transitionTo(to);
        requests.flush(); // run the versioned UPDATE now, so the view below carries the new version
        audits.save(new AuditEvent(id, from, to, actor, cmd.note()));
        log.info("Request #{} {} -> {} by {} (version {} -> {})", id, from, to, actor, oldVersion, request.getVersion());
        return PurchaseRequestView.from(request);
    }

    /**
     * Who may move a request where. Enforced here rather than in a controller, so every entry point
     * (REST, MCP, anything added later) gets the same rules:
     * <ul>
     *   <li>approve or reject a MANAGER-level request: MANAGER or FINANCE</li>
     *   <li>approve or reject a FINANCE-level request: FINANCE</li>
     *   <li>issue a purchase order: BUYER</li>
     *   <li>approve your own request: nobody (separation of duties)</li>
     * </ul>
     * An AGENT can never approve, reject or issue anything: agents raise and track requests, people decide.
     */
    static void authorize(PurchaseRequest request, RequestStatus to, Actor actor) {
        if (actor == null) {
            throw new AccessDeniedException("Sign-in required");
        }
        switch (to) {
            case APPROVED, REJECTED -> {
                boolean financeLevel = request.getApprovalLevel() == ApprovalLevel.FINANCE;
                boolean allowed = financeLevel ? actor.is(Role.FINANCE) : actor.is(Role.MANAGER, Role.FINANCE);
                if (!allowed) {
                    throw denied(request, actor, financeLevel
                            ? "only FINANCE may decide a finance-level request"
                            : "only MANAGER or FINANCE may decide a manager-level request");
                }
                if (to == RequestStatus.APPROVED && actor.name().equalsIgnoreCase(request.getRequester())) {
                    throw denied(request, actor, "nobody may approve their own request");
                }
            }
            case PO_ISSUED -> {
                if (!actor.is(Role.BUYER)) {
                    throw denied(request, actor, "only BUYER may issue a purchase order");
                }
            }
            default -> throw new IllegalStateException("No manual transition to " + to);
        }
    }

    private static AccessDeniedException denied(PurchaseRequest request, Actor actor, String rule) {
        log.warn("Request #{}: {} ({}) refused: {} -> 403", request.getId(), actor.name(), actor.role(), rule);
        return new AccessDeniedException("%s (%s) may not do this to request #%d: %s."
                .formatted(actor.name(), actor.role(), request.getId(), rule));
    }

    // ---- queries --------------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<PurchaseRequestView> list() {
        return requests.findAllWithSupplier().stream().map(PurchaseRequestView::from).toList();
    }

    @Transactional(readOnly = true)
    public List<PurchaseRequestView> pending() {
        return requests.findByStatusWithSupplier(RequestStatus.PENDING_APPROVAL).stream()
                .map(PurchaseRequestView::from).toList();
    }

    @Transactional(readOnly = true)
    public PurchaseRequestView get(Long id) {
        return requests.findWithSupplierById(id).map(PurchaseRequestView::from)
                .orElseThrow(() -> new NotFoundException("Purchase request " + id + " not found"));
    }

    @Transactional(readOnly = true)
    public List<AuditEventView> audit(Long id) {
        if (!requests.existsById(id)) {
            throw new NotFoundException("Purchase request " + id + " not found");
        }
        return audits.findByRequestIdOrderByAtAscIdAsc(id).stream().map(AuditEventView::from).toList();
    }
}
