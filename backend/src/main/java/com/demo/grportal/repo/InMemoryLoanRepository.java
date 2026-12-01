package com.demo.grportal.repo;

import com.demo.grportal.model.LoanAggregate;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.*;
import org.springframework.stereotype.Repository;

/** Atomically reserve UUID, normalized duplicate key and submission without holding locks during setup. */
@Repository
public class InMemoryLoanRepository {
    private final Map<String,LoanAggregate> loans=new ConcurrentHashMap<>();
    private final Map<UUID,LoanAggregate> requests=new ConcurrentHashMap<>();
    private final Map<String,LoanAggregate> duplicates=new ConcurrentHashMap<>();
    private long generation, sequence;
    private ContractRepository catalog;
    /** Attach immutable baseline for lazy read-through without coupling standalone runtime tests to seeding. */
    @org.springframework.beans.factory.annotation.Autowired
    public synchronized void seedCatalog(ContractRepository catalog) {
        this.catalog=catalog;
        sequence=Math.max(sequence,catalog.catalog().history().stream()
            .mapToLong(h->Long.parseLong(h.loanRef().substring(h.loanRef().length()-6))).max().orElse(0));
    }
    /** Describe reservation ownership or an existing matching request. */
    public record Reservation(LoanAggregate loan, boolean owner, String duplicateRef) {}
    /** Read an already reserved UUID before authoritative validation, including an in-flight result. */
    public synchronized Optional<LoanAggregate> byRequest(UUID id) { return Optional.ofNullable(id==null?null:requests.get(id)); }
    /** Serialize the short registry transaction globally so even one UUID with different keys is safe.
     * Notes: Factory must only construct the aggregate and submit audit; never run setup or wait.
     */
    public synchronized Reservation reserve(UUID id,String key,OffsetDateTime now,Duration window,
            BiFunction<String,Long,LoanAggregate> factory) {
        var existing=requests.get(id);
        if(existing!=null) return new Reservation(existing,false,null);
        var matching=duplicates.get(key);
        if(matching!=null && now.toInstant().isBefore(matching.submittedAt.toInstant().plus(window)))
            return new Reservation(null,false,matching.loanRef);
        String ref="GRL-"+now.toLocalDate().format(DateTimeFormatter.BASIC_ISO_DATE)+"-"+String.format(Locale.ROOT,"%06d",++sequence);
        if(sequence>999999) throw new IllegalStateException("Reference capacity exceeded.");
        var loan=factory.apply(ref,generation);
        loans.put(ref,loan);requests.put(id,loan);duplicates.put(key,loan);
        return new Reservation(loan,true,null);
    }
    /** Read the current aggregate only; callers use its guarded snapshot. */
    public synchronized Optional<LoanAggregate> findByRef(String ref) { if(ref==null || !ref.matches("GRL-[0-9]{8}-[0-9]{6}")) return Optional.empty();
        if(!loans.containsKey(ref) && catalog!=null) catalog.catalog().history().stream().filter(h->h.loanRef().equals(ref)).findFirst()
            .ifPresent(h->loans.put(ref,new LoanAggregate(h,generation)));
        return Optional.ofNullable(loans.get(ref)); }
    /** Perform a short mutation only if the aggregate still belongs to the current reset generation. */
    public synchronized boolean mutate(LoanAggregate loan,Consumer<LoanAggregate> mutation) {
        if(loan.generation!=generation || loans.get(loan.loanRef)!=loan) return false;
        mutation.accept(loan);return true;
    }
    /** Expose immutable aggregate inventory for later metrics and deterministic tests. */
    public synchronized List<LoanAggregate> all() { return List.copyOf(loans.values()); }
    /** Carry one coherent display and metric snapshot without leaking setup or audit details. */
    public record View(String loanRef,String loanId,String contractNumber,OffsetDateTime submittedAt,
            OffsetDateTime createdAt,int type,java.math.BigDecimal amount,String status,String reason) {}
    /** Merge immutable baseline with current aggregates by reference; lazy reads never add a second row. */
    public synchronized List<View> views() {
        Map<String,View> merged=new HashMap<>();
        if(catalog!=null) catalog.catalog().history().forEach(h->merged.put(h.loanRef(),new View(h.loanRef(),h.loanId(),
            h.contractNumber(),h.submittedAt(),h.createdAt(),h.type(),h.amount(),h.status(),h.reason())));
        loans.values().forEach(l->{
            var receipt=l.snapshot(l.correlation(),List.of());var baseline=merged.get(l.loanRef);
            String number=l.setupRecord==null?(baseline==null?null:baseline.contractNumber()):l.setupRecord.contractNumber();
            var created=baseline==null?l.events().stream().filter(e->"LOAN_CREATED".equals(e.after()))
                .map(LoanAggregate.Event::timestamp).findFirst().orElse(null):baseline.createdAt();
            String reason=l.events().stream().map(LoanAggregate.Event::reason).filter(Objects::nonNull).reduce((a,b)->b)
                .orElse(baseline==null?null:baseline.reason());
            merged.put(l.loanRef,new View(l.loanRef,receipt.loanId(),number,l.submittedAt,created,receipt.type(),receipt.amount(),receipt.status().name(),reason));
        });
        return merged.values().stream().sorted(Comparator.comparing(View::submittedAt).reversed().thenComparing(View::loanRef)).toList();
    }
    /** Invalidate old operations and clear runtime registries; sequences remain monotonic to avoid aliasing. */
    public synchronized void clearRuntime() { generation++;loans.clear();requests.clear();duplicates.clear(); }
    /** Read the reset epoch for later worker guards. */
    public synchronized long generation() { return generation; }
}
