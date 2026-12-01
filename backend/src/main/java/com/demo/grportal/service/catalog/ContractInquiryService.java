package com.demo.grportal.service.catalog;

import com.demo.grportal.model.ActivityRecord;
import com.demo.grportal.model.ContractRecord;
import com.demo.grportal.repo.ContractRepository;
import com.demo.grportal.service.context.QuoteService;
import com.demo.grportal.service.context.EligibilityService;
import com.demo.grportal.service.calendar.BusinessDateProvider;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Service;

/** Compose safe inquiry and operational history from immutable seed and authoritative services. */
@Service
public class ContractInquiryService {
    private final ContractRepository repository;
    private final ContractQueryService queries;
    private final QuoteService quotes;
    private final EligibilityService eligibility;
    private final BusinessDateProvider dates;
    private com.demo.grportal.repo.InMemoryLoanRepository loans;
    private long staleMinutes=30;
    /** Attach the authoritative lifecycle store while preserving standalone catalog construction. */
    @org.springframework.beans.factory.annotation.Autowired
    public void runtime(com.demo.grportal.repo.InMemoryLoanRepository loans,
            @org.springframework.beans.factory.annotation.Value("${loan.stale-threshold-minutes:30}") long minutes) {
        if(minutes<30) throw new IllegalArgumentException("Invalid stale threshold.");
        this.loans=loans;this.staleMinutes=minutes;
    }
    /** Inject catalog, quote, policy and time without creating session loan state. */
    public ContractInquiryService(ContractRepository repository, ContractQueryService queries, QuoteService quotes,
            EligibilityService eligibility, BusinessDateProvider dates) {
        this.repository=repository; this.queries=queries; this.quotes=quotes; this.eligibility=eligibility; this.dates=dates;
    }
    /** Carry safe party identity and explicit historical evidence. */
    public record Inquiry(ContractQueryService.Summary contract, Owner owner, String annuitantName,
        SeedLoader.Agent servicingAgent, QuoteService.Quote quote, EligibilityService.Eligibility eligibility,
        List<ActivityRecord.OutstandingLoan> outstandingLoans, List<Row> history, OffsetDateTime seedInstant) {}
    /** Carry postal display fields but never the stored identifier. */
    public record Owner(String name, ContractRecord.Address address, String ownerSsnMasked) {}
    /** Carry display-safe activity without exposing setup or audit snapshots to viewers. */
    public record Row(String loanRef, String loanId, String contractNumber, String ownerName, String time,
        LocalDate businessDate, int type, BigDecimal amount, String status, String reason) {}
    /** Carry exact operational metric keys and counts used in computed subtitles. */
    public record Metrics(long submittedOnBusinessDate, BigDecimal straightThroughPercent, long openDisbursementFailures,
        long heldForBlackout, long staleCreated) {}
    /** Carry current server time separately from the reproducible historical baseline. */
    public record Activity(LocalDate businessDate, String zone, BusinessDateProvider.Blackout blackout, Metrics metrics,
        List<Row> recent, List<Row> needsLook, OffsetDateTime seedInstant, long triggeredCount, long completedCount) {}
    /** Resolve exact identity before composing masked party and quote information. */
    public Inquiry inquiry(String number) {
        var summary=queries.exact(number);
        var c=repository.find(summary.contractNumber()).orElseThrow(ContractQueryService.NotFound::new);
        var p=repository.plan(c.planId()).orElse(null);
        var agent=repository.catalog().agents().stream().filter(a -> a.agentId().equals(c.agentId())).findFirst().orElseThrow();
        return new Inquiry(summary, new Owner(c.ownerName(), c.ownerAddress(), summary.ownerSsnMasked()), c.annuitantName(),
            agent, quotes.quote(c,p), eligibility.eligibility(c,p), repository.catalog().outstandingLoans().stream()
            .filter(o -> o.contractNumber().equals(c.contractNumber())).toList(), orderedHistory().stream()
            .filter(h -> h.contractNumber().equals(c.contractNumber())).map(this::row).toList(), repository.catalog().seedInstant());
    }
    /** Compute activity from actual immutable history and a single authoritative instant. */
    public Activity activity() {
        var date=dates.current(); var history=orderedHistory();
        long triggered=count(history,"DISB_TRIGGERED"), failed=count(history,"DISB_FAILED"), completed=triggered+failed;
        var rate=completed==0 ? BigDecimal.ZERO.setScale(1) : BigDecimal.valueOf(triggered*100).divide(BigDecimal.valueOf(completed),1,RoundingMode.HALF_UP);
        long stale=history.stream().filter(h -> h.status().equals("LOAN_CREATED") && h.createdAt()!=null && h.createdAt().toInstant()
            .isBefore(date.now().toInstant().minusSeconds(staleMinutes*60))).count();
        var metrics=new Metrics(history.stream().filter(h -> h.submittedAt().toLocalDate().equals(date.businessDate())).count(),rate,failed,
            count(history,"HELD_BLACKOUT"),stale);
        return new Activity(date.businessDate(),date.zone(),date.blackout(),metrics,history.stream().limit(12).map(this::row).toList(),
            history.stream().filter(h -> Set.of("DISB_FAILED","REJECTED").contains(h.status())).map(this::row).toList(),
            repository.catalog().seedInstant(),triggered,completed);
    }
    /** Order by actual submission instant with a stable reference tie-breaker. */
    private List<com.demo.grportal.repo.InMemoryLoanRepository.View> orderedHistory() {
        if(loans!=null) return loans.views();
        return repository.catalog().history().stream().map(h->new com.demo.grportal.repo.InMemoryLoanRepository.View(
            h.loanRef(),h.loanId(),h.contractNumber(),h.submittedAt(),h.createdAt(),h.type(),h.amount(),h.status(),h.reason()))
            .sorted(Comparator.comparing(com.demo.grportal.repo.InMemoryLoanRepository.View::submittedAt).reversed()
            .thenComparing(com.demo.grportal.repo.InMemoryLoanRepository.View::loanRef)).toList();
    }
    /** Count status without relying on a fixture-specific constant. */
    private static long count(List<com.demo.grportal.repo.InMemoryLoanRepository.View> rows, String status) {
        return rows.stream().filter(h -> h.status().equals(status)).count();
    }
    /** Format New York activity time on the server, avoiding browser-local reinterpretation. */
    private Row row(com.demo.grportal.repo.InMemoryLoanRepository.View h) {
        return new Row(h.loanRef(),h.loanId(),h.contractNumber(),repository.find(h.contractNumber()).orElseThrow().ownerName(),
            h.submittedAt().atZoneSameInstant(BusinessDateProvider.ZONE).format(java.time.format.DateTimeFormatter.ofPattern("MM/dd/yyyy HH:mm z")),
            h.submittedAt().toLocalDate(),h.type(),h.amount(),h.status(),h.reason());
    }
}
