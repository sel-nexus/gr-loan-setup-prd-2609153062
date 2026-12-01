package com.demo.grportal.catalog;

import com.demo.grportal.repo.ContractRepository;
import com.demo.grportal.service.catalog.ContractQueryService;
import com.demo.grportal.service.catalog.SeedLoader;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

/** Exercise strict fixture loading, actual repository queries and protected HTTP reads. */
@SpringBootTest
@AutoConfigureMockMvc
class CatalogTest {
    @Autowired SeedLoader loader;
    @Autowired ContractRepository repository;
    @Autowired ContractQueryService queries;
    @Autowired ObjectMapper mapper;
    @Autowired MockMvc mvc;
    /** Create a configured authenticated session rather than client-controlled role claims. */
    private MockHttpSession login(String id) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf()).contentType("application/json")
            .content("{\"userId\":\"" + id + "\",\"password\":\"demo\"}"))
            .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
    }
    /** Read packaged test input without altering the actual baseline. */
    private String seed(String name) throws Exception {
        try (var input = new ClassPathResource("stub-data/" + name).getInputStream()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
    /** Feed independent mutable test copies through the real strict loader. */
    private SeedLoader.Catalog parse(String canonical, String population) {
        return loader.load(new ByteArrayInputStream(canonical.getBytes(StandardCharsets.UTF_8)),
            new ByteArrayInputStream(population.getBytes(StandardCharsets.UTF_8)));
    }
    /** Prove catalog size, canonical omissions, synthetic masking and immutable stable ordering. */
    @Test void canonicalAndPopulationIntegrity() {
        var catalog = loader.load();
        assertThat(catalog.contracts()).hasSize(35); assertThat(catalog.plans()).hasSize(7); assertThat(catalog.agents()).hasSize(3);
        assertThat(repository.find("GR1000003")).isEmpty(); assertThat(repository.find(null)).isEmpty();
        assertThat(repository.plan(null)).isEmpty(); assertThat(repository.plan("P-999")).isEmpty();
        assertThat(repository.all()).extracting(c -> c.contractNumber()).isSorted();
        assertThatThrownBy(() -> repository.all().clear()).isInstanceOf(UnsupportedOperationException.class);
        var jordan = repository.find("GR1000001").orElseThrow();
        assertThat(jordan.ownerAddress().address1()).isEqualTo("100 Main Street");
        assertThat(jordan.ownerAddress().address2()).isEqualTo("Suite 200");
        assertThat(jordan.ownerAddress().zip()).isEqualTo("06103");
        assertThat(queries.exact("gr1000001").ownerSsnMasked()).isEqualTo("***-**-4821");
        assertThat(queries.exact("GR1000010").planId()).isNull();
        var population = repository.all().stream().filter(c -> c.contractNumber().compareTo("GR1000013") >= 0).toList();
        assertThat(population).hasSize(24);
        assertThat(population.stream().filter(c -> c.outstandingLoanCount() == 1)).hasSize(8);
        for (var c : population) {
            assertThat(c.vestedBalance()).isBetween(new BigDecimal("15000.00"), new BigDecimal("250000.00"));
            assertThat(c.vestedBalance().remainder(BigDecimal.ONE)).isEqualByComparingTo("0");
            assertThat(c.ownerAddress().validAddress()).isTrue(); assertThat(c.loanInDefault()).isFalse();
            assertThat(c.effectiveMaxLoans()).isEqualTo(c.outstandingLoanCount() == 1 ? 2 : 1);
        }
        assertThat(catalog.plans()).allSatisfy(p -> assertThat(p.maxLoans()).isEqualTo(1));
        // Deterministic approved unspecified default-loan fixture: Reese has $8,000 outstanding/highest.
        assertThat(repository.find("GR1000012").orElseThrow().outstandingLoanBalance()).isEqualByComparingTo("8000.00");
    }
    /** Preserve every specified canonical address and balance through actual seed loading. */
    @Test void exactCanonicalAddressesAndBalances() {
        String[][] expected = {
            {"1","100 Main Street","Hartford","CT","06103","120000","0","0","0"},
            {"2","18 Broad Street","Columbus","OH","43215","18000","0","0","0"},
            {"4","400 Park Avenue","Austin","TX","78701","60000","0","0","0"},
            {"5","22 King Street","Albany","NY","12207","90000","1","12000","12000"},
            {"6","55 State Street","Boston","MA","02109","200000","0","0","20000"},
            {"7","810 Lake Shore Drive","Chicago","IL","60611","80000","0","0","0"},
            {"8","90 Market Street","Philadelphia","PA","19106","80000","0","0","0"}
        };
        for (var row : expected) {
            var c = repository.find("GR10000" + String.format("%02d", Integer.parseInt(row[0]))).orElseThrow();
            assertThat(c.ownerAddress().address1()).isEqualTo(row[1]); assertThat(c.ownerAddress().city()).isEqualTo(row[2]);
            assertThat(c.ownerAddress().state()).isEqualTo(row[3]); assertThat(c.ownerAddress().zip()).isEqualTo(row[4]);
            assertThat(c.vestedBalance()).isEqualByComparingTo(row[5]); assertThat(c.outstandingLoanCount()).isEqualTo(Integer.parseInt(row[6]));
            assertThat(c.outstandingLoanBalance()).isEqualByComparingTo(row[7]); assertThat(c.highestBalanceLast12Months()).isEqualByComparingTo(row[8]);
        }
        assertThat(repository.find("GR1000004").orElseThrow().ownerAddress().validAddress()).isFalse();
    }
    /** Exercise number, owner, plan identifier/name, blank and literal security-like filters. */
    @Test void stableQueryHappyAndNegativePaths() {
        assertThat(queries.search(null)).hasSize(35); assertThat(queries.search("   ")).hasSize(35);
        assertThat(queries.search(" jordan ")).extracting(c -> c.contractNumber()).containsExactly("GR1000001");
        assertThat(queries.search("GR1000036")).hasSize(1);
        assertThat(queries.search("p-300")).isNotEmpty().allSatisfy(c -> assertThat(c.planId()).isEqualTo("P-300"));
        assertThat(queries.search("hospital")).isNotEmpty().allSatisfy(c -> assertThat(c.planName()).contains("Hospital"));
        assertThat(queries.search("<script>alert(1)</script>")).isEmpty(); assertThat(queries.search("' OR 1=1 --")).isEmpty();
        assertThatThrownBy(() -> queries.search("x".repeat(101))).isInstanceOf(ContractQueryService.InvalidQuery.class);
        assertThatThrownBy(() -> queries.search("a\nb")).isInstanceOf(ContractQueryService.InvalidQuery.class);
        assertThatThrownBy(() -> queries.exact(null)).isInstanceOf(ContractQueryService.InvalidQuery.class);
        assertThatThrownBy(() -> queries.exact("../../etc")).isInstanceOf(ContractQueryService.InvalidQuery.class);
        assertThatThrownBy(() -> queries.exact("GR9999999")).isInstanceOf(ContractQueryService.NotFound.class);
    }
    /** Reject malformed JSON and unknown/missing fields using fixed safe startup errors. */
    @ParameterizedTest @ValueSource(strings = {"{", "null", "{}", "{\"plans\":[],\"agents\":[],\"contracts\":[],\"extra\":1}"})
    void malformedSeed(String input) throws Exception {
        assertThatThrownBy(() -> parse(input, seed("population.json"))).isInstanceOf(IllegalStateException.class)
            .hasMessage("Invalid packaged catalog.").hasNoCause();
    }
    /** Reject duplicate identities, invalid references, incomplete addresses and contradictory balances. */
    @ParameterizedTest @ValueSource(strings = {"contractNumber","planId","agentId","vestedBalance","outstandingLoanCount","outstandingLoanBalance","highestBalanceLast12Months","ssnLastFour","product","status","effectiveMaxLoans","loanInDefault","ownerName","ownerAddress","planDuplicate","agentDuplicate","planMissing","amountMissing","negativeHigh","fractional","addressBlank"})
    void invalidSeedFields(String field) throws Exception {
        var baseline = (ObjectNode) mapper.readTree(seed("contracts.json"));
        var c = (ObjectNode) baseline.withArray("contracts").get(0);
        switch (field) {
            case "contractNumber" -> c.put(field,"GR1000002");
            case "planId" -> c.put(field,"P-999");
            case "agentId" -> c.put(field,"AGT-9999");
            case "vestedBalance" -> c.put(field,"-1.00");
            case "outstandingLoanCount" -> c.put(field,-1);
            case "outstandingLoanBalance" -> c.put(field,"1.00");
            case "highestBalanceLast12Months" -> { c.put("outstandingLoanCount",1); c.put("outstandingLoanBalance","5.00"); }
            case "ssnLastFour" -> c.put(field,"123456789");
            case "product" -> c.put(field,"unknown");
            case "status" -> c.put(field,"unknown");
            case "effectiveMaxLoans" -> c.put(field,0);
            case "loanInDefault" -> c.put(field,true);
            case "ownerName" -> c.put(field,"");
            case "ownerAddress" -> ((ObjectNode)c.get(field)).put("zip","bad");
            case "planDuplicate" -> baseline.withArray("plans").add(baseline.withArray("plans").get(0).deepCopy());
            case "agentDuplicate" -> baseline.withArray("agents").add(baseline.withArray("agents").get(0).deepCopy());
            case "planMissing" -> c.putNull("planId");
            case "amountMissing" -> c.remove("vestedBalance");
            case "negativeHigh" -> c.put("highestBalanceLast12Months","-1.00");
            case "fractional" -> c.put("vestedBalance","1.001");
            case "addressBlank" -> ((ObjectNode)c.get("ownerAddress")).put("address1"," ");
        }
        assertThatThrownBy(() -> parse(baseline.toString(), seed("population.json"))).hasMessage("Invalid packaged catalog.");
    }
    /** Prove all configured roles can browse safe public fields without CSRF on safe GETs. */
    @ParameterizedTest @ValueSource(strings = {"ana.analyst","tom.lead","sam.support","vic.viewer"})
    void roleMatrix(String id) throws Exception {
        var session = login(id);
        mvc.perform(get("/api/contracts").session(session).param("q","Jordan").header("X-Correlation-Id","catalog-test"))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store, private"))
            .andExpect(jsonPath("$.correlationId").value("catalog-test")).andExpect(jsonPath("$.contracts.length()").value(1))
            .andExpect(jsonPath("$.contracts[0].ownerName").value("Jordan Avery"))
            .andExpect(jsonPath("$.contracts[0].ownerSsnMasked").value("***-**-4821"))
            .andExpect(jsonPath("$.contracts[0].ssnLastFour").doesNotExist()).andExpect(jsonPath("$.contracts[0].ownerAddress").doesNotExist());
        mvc.perform(get("/api/contracts/GR1000010").session(session)).andExpect(status().isOk())
            .andExpect(jsonPath("$.contract.product").value("457(b)")).andExpect(jsonPath("$.contract.planId").isEmpty());
    }
    /** Preserve 401/403 before lookup and genuine 404 versus safe validation 400. */
    @Test void httpNegativeSecurityAndValidation() throws Exception {
        mvc.perform(get("/api/contracts")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/contracts/GR9999999")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/contracts/GR9999999").with(user("wrong").roles("LOAN_SETUP"))).andExpect(status().isForbidden());
        var session=login("vic.viewer");
        mvc.perform(get("/api/contracts").session(session)).andExpect(status().isOk()).andExpect(jsonPath("$.contracts.length()").value(35));
        mvc.perform(get("/api/contracts/GR9999999").session(session)).andExpect(status().isNotFound())
            .andExpect(jsonPath("$.messages[0].text").value("Contract not found."));
        mvc.perform(get("/api/contracts/bad!").session(session)).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.messages[0].text").value("Invalid request."));
        for(var q : List.of("x".repeat(101),"x\ny")) mvc.perform(get("/api/contracts").session(session).param("q",q))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.messages[0].code").value("INVALID_REQUEST"));
        for(var q : List.of("<script>","' OR 1=1 --","../../etc")) mvc.perform(get("/api/contracts").session(session).param("q",q))
            .andExpect(status().isOk()).andExpect(jsonPath("$.contracts.length()").value(0));
    }
}
