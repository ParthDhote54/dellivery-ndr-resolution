package com.dellivery.reschedule;

import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.json.JsonMapper;

interface CandidateReader {
    enum Day { TODAY,TOMORROW,UNKNOWN }
    enum Window { MORNING,AFTERNOON,EVENING,UNKNOWN }
    record Projection(Language language,Day day,Window window,boolean ambiguous) {}
    record Candidate(Day day,Window window,boolean clarify) {}
    record Observation(String outcome,Candidate candidate,Long inputTokens,Long outputTokens,long durationMs) {}
    Observation read(Projection projection);

    /**
     * Privacy boundary: only a small vocabulary of scheduling tokens leaves this projection.
     * Any other token (including a name, address, order reference, arbitrary text or identifying number) blocks it.
     */
    static Optional<Projection> project(String text,Language language,boolean protectedTurn) {
        if(protectedTurn||language==Language.UNKNOWN||Language.withdrawal(text)||text==null||text.length()>48)return Optional.empty();
        String normalized=Language.scheduleWords(text);
        var words=Set.copyOf(java.util.Arrays.asList(normalized.split(" +")));
        if(words.isEmpty()||!Set.of("today","tomorrow","morning","afternoon","evening","or","maybe","please","kal").containsAll(words))
            return Optional.empty();
        Day day=words.contains("today")^words.contains("tomorrow")?(words.contains("today")?Day.TODAY:Day.TOMORROW):Day.UNKNOWN;
        int windows=(words.contains("morning")?1:0)+(words.contains("afternoon")?1:0)+(words.contains("evening")?1:0);
        Window window=windows!=1?Window.UNKNOWN:words.contains("morning")?Window.MORNING:words.contains("afternoon")?Window.AFTERNOON:Window.EVENING;
        return Optional.of(new Projection(language,day,window,words.contains("kal")||words.contains("maybe")||words.contains("or")||day==Day.UNKNOWN||windows!=1));
    }

    static Candidate validate(Projection source,String json) {
        if(json==null||json.length()>256)return null;
        try{
            var tree=JsonMapper.builder().build().readTree(json);
            if(!tree.isObject()||tree.size()!=3||!tree.path("day").isTextual()||!tree.path("window").isTextual()||!tree.path("clarify").isBoolean())return null;
            var result=new Candidate(Day.valueOf(tree.path("day").asString()),Window.valueOf(tree.path("window").asString()),tree.path("clarify").asBoolean());
            // The reader cannot introduce facts removed by the projector or resolve an ambiguous alternative by guessing.
            if(result.day()!=source.day()&&result.day()!=Day.UNKNOWN||result.window()!=source.window()&&result.window()!=Window.UNKNOWN
                    ||source.ambiguous()&&!result.clarify())return null;
            return result;
        }catch(RuntimeException invalid){return null;}
    }
}
