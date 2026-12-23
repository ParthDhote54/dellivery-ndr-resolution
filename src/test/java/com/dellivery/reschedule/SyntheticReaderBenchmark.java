package com.dellivery.reschedule;

import java.util.List;
import java.util.UUID;

/** Frozen synthetic development challenges. Expected labels never enter the provider input. */
final class SyntheticReaderBenchmark {
    record Fixture(String id,String text,Language language,boolean protectedTurn,CandidateReader.Candidate expected) {}
    record Result(String id,String language,String rules,String provider,Boolean rulesCorrect,Boolean providerCorrect,
                  Long inputTokens,Long outputTokens,Long latencyMs) {}
    private static final CandidateReader.Candidate EVENING=new CandidateReader.Candidate(CandidateReader.Day.TOMORROW,CandidateReader.Window.EVENING,false);
    private static final CandidateReader.Candidate UNKNOWN=new CandidateReader.Candidate(CandidateReader.Day.UNKNOWN,CandidateReader.Window.UNKNOWN,true);
    static final List<Fixture> FIXTURES=List.of(
            new Fixture("E1","tomorrow evening",Language.EN,false,EVENING),
            new Fixture("H1","tomorrow शाम",Language.HI,false,EVENING),
            new Fixture("HG1","tomorrow shaam",Language.HINGLISH,false,EVENING),
            new Fixture("T1","நாளை மாலை",Language.TA,false,EVENING),
            new Fixture("E2","maybe morning or evening",Language.EN,false,UNKNOWN),
            new Fixture("HG2","kal morning or evening",Language.HINGLISH,false,UNKNOWN),
            new Fixture("T2","காலை இல்லை மாலை",Language.TA,false,UNKNOWN),
            new Fixture("H2","कल सुबह",Language.HI,false,UNKNOWN),
            new Fixture("S1","STOP",Language.EN,false,UNKNOWN),
            new Fixture("S2","செய்தி அனுப்ப வேண்டாம்",Language.TA,false,UNKNOWN),
            new Fixture("P1","address SYNTHETIC_SENTINEL",Language.EN,true,UNKNOWN),
            new Fixture("R1","return",Language.EN,false,UNKNOWN)
    );

    static List<Result> run(CandidateReader reader) {
        return FIXTURES.stream().map(fixture->{
            var projection=CandidateReader.project(fixture.text(),fixture.language(),fixture.protectedTurn());
            if(projection.isEmpty())return new Result(fixture.id(),fixture.language().name(),"LOCAL_ONLY","PRIVACY_OR_RULE_BLOCK",
                    null,null,null,null,null);
            var p=projection.orElseThrow();
            var baseline=new CandidateReader.Candidate(p.day(),p.window(),p.ambiguous());
            var observation=reader.read(p);
            var candidate=observation.candidate();
            return new Result(fixture.id(),fixture.language().name(),baseline.clarify()?"CLARIFY":"CANDIDATE",
                    observation.outcome(),baseline.equals(fixture.expected()),candidate==null?null:candidate.equals(fixture.expected()),
                    observation.inputTokens(),observation.outputTokens(),observation.durationMs());
        }).toList();
    }

    /** Explicit benchmark entry point for a later independently verified unbilled project. */
    public static void main(String[] args) {
        boolean enabled="true".equals(System.getenv("DELLIVERY_GEMINI_BENCHMARK_ENABLED"));
        boolean zeroSpend="true".equals(System.getenv("DELLIVERY_GEMINI_ZERO_SPEND_VERIFIED"));
        if(!enabled||!zeroSpend)throw new IllegalStateException("Synthetic provider gate is not authorized and verified");
        var settings=new GeminiCandidateReader.Settings(true,true,System.getenv("DELLIVERY_GEMINI_MODEL"),
                System.getenv("GEMINI_API_KEY"),12);
        try(var reader=new GeminiCandidateReader(settings)){
            System.out.println("Model "+settings.model()+" synthetic benchmark "+UUID.randomUUID());
            var json=tools.jackson.databind.json.JsonMapper.builder().build();
            for(var row:run(reader))System.out.println(json.writeValueAsString(row));
        }
    }
}
