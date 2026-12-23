package com.dellivery.reschedule;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

final class Desk {
    record Row(UUID id,String reason,String brand,String language,String owner,String status,String contactState,
               OffsetDateTime updatedAt,OffsetDateTime openedAt,OffsetDateTime deadline) {}
    record Metrics(long eligible,long opened,long replied,long verified,long bookings,long unresolved,long held,
                   long overdue,long human,Double medianMinutes,long reminders,long eligibleShipments,long onTimeOpenings) {}
    record Usage(long acceptedSyntheticMessages,long tenantTmsReservations,long providerCalls,Double costInr,
                 String denominator,long denominatorCount,String costState) {}
    record Result(List<Row> rows,Metrics metrics,String scanState,OffsetDateTime scanUpdatedAt,Integer nextOffset,Usage usage) {}
    private record Scan(String state,OffsetDateTime updatedAt) {}
    private final JdbcTemplate jdbc;
    private final UUID tenant;
    Desk(JdbcTemplate jdbc,UUID tenant){this.jdbc=jdbc;this.tenant=tenant;}

    Result query(String search,String reason,String state,String brand,String owner,String language,int offset) {
        if(offset<0||offset>10000||search.length()>36||!search.matches("[0-9a-fA-F-]*")
                ||List.of(reason,state,brand,owner,language).stream().anyMatch(s->s.length()>40)) throw new Reschedule.Conflict();
        String cte="""
                WITH base AS (
                  SELECT c.id,c.shipment_id,c.reason,c.brand,c.language,case when c.owner_epoch>0 then 'HUMAN' else 'AUTOMATION' end owner,
                     case when g.suppressed then 'SUPPRESSED' when a.state is not null then a.state
                       when c.owner_epoch>0 then 'HUMAN_OWNER' else 'OPEN' end status,
                     case when g.suppressed then 'SUPPRESSED' when g.id is null then 'SCOPE_UNKNOWN' else 'IN_SCOPE' end contact,
                     greatest(c.observed_at,coalesce(t.recorded_at,c.observed_at)) updated_at,c.opened_at,c.replied_at,c.due_at,
                     c.observed_at,a.verified_at,a.state action_state,a.kind,coalesce(o.state,'NOT_REQUIRED') sync,c.reminder_at,
                     (SELECT count(*) FROM case_timeline h WHERE h.tenant_id=c.tenant_id AND h.case_id=c.id
                        AND h.event='HUMAN_QUESTION_ACCEPTED_SYNTHETIC') human_messages,
                     NOT EXISTS(SELECT 1 FROM ndr_case later WHERE later.tenant_id=c.tenant_id
                         AND later.shipment_id=c.shipment_id AND later.failed_attempt>c.failed_attempt) current_failure,
                     case when a.state in ('INCIDENT','SENDING','HELD') then 0
                          when g.suppressed and coalesce(o.state,'PENDING')<>'VERIFIED' then 1
                          when c.due_at<clock_timestamp() then 2 else 3 end priority
                  FROM ndr_case c JOIN shipment s ON (c.tenant_id,c.shipment_id)=(s.tenant_id,s.id)
                  LEFT JOIN contact_guard g ON (g.tenant_id,g.id)=(s.tenant_id,s.contact_id)
                  LEFT JOIN opt_out_obligation o ON (o.tenant_id,o.shipment_id)=(s.tenant_id,s.id)
                  LEFT JOIN LATERAL(SELECT state,kind,verified_at FROM shipment_action a
                    WHERE a.tenant_id=c.tenant_id AND a.case_id=c.id ORDER BY a.revision DESC LIMIT 1) a ON true
                  LEFT JOIN LATERAL(SELECT recorded_at FROM case_timeline t WHERE t.tenant_id=c.tenant_id AND t.case_id=c.id
                    ORDER BY sequence DESC LIMIT 1) t ON true
                  WHERE c.tenant_id=? AND (c.target_verified OR EXISTS(SELECT 1 FROM scan_member m JOIN intake_scan i
                    ON (i.tenant_id,i.id)=(m.tenant_id,m.scan_id)
                    WHERE m.tenant_id=c.tenant_id AND m.case_id=c.id AND i.state='COMPLETE'))
                ), filtered AS(SELECT * FROM base WHERE cast(id as text) LIKE ? AND (?='' OR reason=?)
                    AND (?='' OR status=? OR (?='OVERDUE' AND due_at<clock_timestamp())
                         OR (?='SUPPRESSION_DEBT' AND contact='SUPPRESSED' AND sync<>'VERIFIED'))
                    AND (?='' OR brand=?) AND (?='' OR owner=?) AND (?='' OR language=?))
                """;
        Object[] args={tenant,search.toLowerCase(Locale.ROOT)+"%",reason,reason,state,state,state,state,brand,brand,owner,owner,language,language};
        var metrics=jdbc.queryForObject(cte+"""
                SELECT count(*),count(opened_at),count(replied_at),
                       count(*) FILTER(WHERE action_state='VERIFIED' AND current_failure),
                       count(*) FILTER(WHERE action_state='VERIFIED' AND kind='REATTEMPT' AND current_failure),
                       count(*) FILTER(WHERE action_state IS DISTINCT FROM 'VERIFIED'),
                       count(*) FILTER(WHERE action_state IN ('HELD','SENDING','INCIDENT')),
                       count(*) FILTER(WHERE due_at<clock_timestamp()),count(*) FILTER(WHERE owner='HUMAN'),
                       percentile_cont(.5) within group(order by extract(epoch from verified_at-observed_at)/60)
                         FILTER(WHERE action_state='VERIFIED' AND current_failure AND verified_at>=observed_at),
                       count(reminder_at),count(DISTINCT shipment_id),
                       count(*) FILTER(WHERE opened_at>=observed_at AND opened_at<=observed_at+interval '30 minutes')
                FROM filtered
                """,(r,n)->new Metrics(r.getLong(1),r.getLong(2),r.getLong(3),r.getLong(4),r.getLong(5),r.getLong(6),
                r.getLong(7),r.getLong(8),r.getLong(9),r.getObject(10,Double.class),r.getLong(11),r.getLong(12),r.getLong(13)),args);
        Object[] page=java.util.Arrays.copyOf(args,args.length+1);page[args.length]=offset;
        var list=jdbc.query(cte+"""
                SELECT id,reason,brand,language,owner,status,contact,updated_at,opened_at,due_at
                FROM filtered ORDER BY priority,observed_at,id OFFSET ? LIMIT 51
                """,(r,n)->new Row(r.getObject(1,UUID.class),r.getString(2),r.getString(3),r.getString(4),
                r.getString(5),r.getString(6),r.getString(7),r.getObject(8,OffsetDateTime.class),
                r.getObject(9,OffsetDateTime.class),r.getObject(10,OffsetDateTime.class)),page);
        var scan=jdbc.query("SELECT state,updated_at FROM intake_scan WHERE tenant_id=? ORDER BY updated_at DESC LIMIT 1",
                (r,n)->new Scan(r.getString(1),r.getObject(2,OffsetDateTime.class)),tenant).stream().findFirst().orElse(null);
        Long reservations=jdbc.queryForObject("SELECT coalesce(sum(total_starts),0) FROM tms_budget WHERE tenant_id=?",Long.class,tenant);
        Long humanMessages=jdbc.queryForObject(cte+" SELECT coalesce(sum(human_messages),0) FROM filtered",Long.class,args);
        var usage=new Usage(metrics.opened()+metrics.reminders()+humanMessages,reservations,0,null,"Verified current booking proxy",
                metrics.bookings(),"UNAVAILABLE — actual channel, infrastructure and staff costs unmeasured");
        return new Result(list.stream().limit(50).toList(),metrics,scan==null?"UNAVAILABLE":scan.state(),
                scan==null?null:scan.updatedAt(),list.size()>50?offset+50:null,usage);
    }
}
