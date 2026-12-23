package com.dellivery.reschedule;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ReaderContractTest {
    @Test void pairedSyntheticFixtureReportsProjectionBlocksAndInvalidOutputs() {
        var calls=new AtomicInteger();
        var rows=SyntheticReaderBenchmark.run(projection->{
            int call=calls.incrementAndGet();
            if(call==2)return new CandidateReader.Observation("TIMEOUT_OR_TRANSPORT",null,null,null,5000);
            if(call==3)return new CandidateReader.Observation("SCHEMA_OR_SEMANTIC_FAILURE",null,null,null,2);
            var candidate=new CandidateReader.Candidate(projection.day(),projection.window(),projection.ambiguous());
            return new CandidateReader.Observation("CANDIDATE",candidate,null,null,1);
        });
        assertThat(rows).hasSize(12);
        assertThat(calls.get()).isEqualTo(6);
        assertThat(rows.stream().filter(row->row.provider().equals("PRIVACY_OR_RULE_BLOCK"))).hasSize(6);
        assertThat(rows.stream().filter(row->row.provider().equals("TIMEOUT_OR_TRANSPORT"))).hasSize(1);
        assertThat(rows.stream().filter(row->row.provider().equals("SCHEMA_OR_SEMANTIC_FAILURE"))).hasSize(1);
        assertThat(rows).allMatch(row->row.inputTokens()==null&&row.outputTokens()==null);
    }
}
