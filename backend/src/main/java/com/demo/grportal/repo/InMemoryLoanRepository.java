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
    public void seedCatalog(ContractRepository catalog) { this.catalog=catalog; }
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
    /** Invalidate old operations and clear runtime registries; sequences remain monotonic to avoid aliasing. */
    public synchronized void clearRuntime() { generation++;loans.clear();requests.clear();duplicates.clear(); }
    /** Read the reset epoch for later worker guards. */
    public synchronized long generation() { return generation; }
}
