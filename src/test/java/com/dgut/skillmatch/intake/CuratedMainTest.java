package com.dgut.skillmatch.intake;

import com.dgut.skillmatch.DbFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static com.dgut.skillmatch.intake.CuratedMain.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class CuratedMainTest {
    private final Instant now = Instant.now();
    private final LocalDate date = LocalDate.ofInstant(now,ZoneOffset.UTC);
    private final String source = "test" + UUID.randomUUID().toString().substring(0,8);
    private final String row = """
            {"id":"abc","employer":"Example Org","title":"Demo Analyst","location":"Berlin",
            "url":"https://careers.example.org/jobs/abc","reportedAt":"%s","closesAt":null}
            """.formatted(date.minusDays(1));
    private String sample(String rows) {
        return "{\"observedAt\":\"" + now.minusSeconds(5) + "\",\"jobs\":[" + rows + "]}";
    }
    private String rights(String body) {
        return """
                {"sourceId":"%s","scope":"PRIVATE_RESEARCH_ONLY","approvalRef":"EXAMPLE-ONLY",
                 "approvedThrough":"%s","licenseId":"demo","licenseUrl":"https://example.org/license",
                 "datasetUrl":"https://example.org/data","itemPrefix":"https://careers.example.org/jobs/",
                 "sourceZone":"Europe/Berlin","attribution":"Sample data, modified for test",
                 "payloadSha256":"%s"}
                """.formatted(source,date.plusDays(5),IntakeAdapter.sha256(body.getBytes(UTF_8)));
    }
    private Capture capture(String body) throws Exception {
        return parse(rights(body).getBytes(UTF_8),body.getBytes(UTF_8),now);
    }

    @Test
    void validatesExactMetadataAndSnapshotRights() throws Exception {
        var body = sample(row);
        var p = capture(body);
        assertNull(p.entries().getFirst().closes());
        assertEquals(date.minusDays(1),p.entries().getFirst().reported());
        for (String invalid: new String[]{
                rights(body).replace("PRIVATE_RESEARCH_ONLY","PUBLISH"),
                rights(body).replace(date.plusDays(5).toString(),date.minusDays(1).toString()),
                rights(body).replace("careers.example.org","not-approved.invalid"),
                rights(body).replace("Sample data, modified for test","")}) {
            assertThrows(IllegalArgumentException.class,()->parse(invalid.getBytes(UTF_8),body.getBytes(UTF_8),now));
        }
        assertThrows(IllegalArgumentException.class,()->parse(rights(body).getBytes(UTF_8),(body+" ").getBytes(UTF_8),now));
    }

    @Test
    void noContactsStaleObservationsDuplicateIdsOrUnapprovedFields() {
        for (String body : new String[]{
                sample(row+","+row),sample(row.replace("Demo Analyst","name@example.org")),
                sample(row.replace("\"title\":","\"salary\":123,\"title\":")),
                sample(row.replace("/jobs/abc","/jobs/abc?ref=me")),
                sample(row.replace(date.minusDays(1).toString(),date.plusDays(1).toString())),
                sample(row).replace(now.minusSeconds(5).toString(),now.minusSeconds(48*3600).toString())}) {
            assertThrows(IllegalArgumentException.class,()->capture(body));
        }
    }

    @Test
    void offlinePreviewNeedsNoDbAndStageRequiresIndependentPin(@TempDir Path dir) throws Exception {
        var body = sample(row);
        var m = Files.writeString(dir.resolve("rights.json"),rights(body));
        var jobs = Files.writeString(dir.resolve("jobs.json"),body);
        assertEquals(0,run(new String[]{"--check",m.toString(),jobs.toString()},Map.of()));
        assertEquals(2,run(new String[]{"--stage",m.toString(),jobs.toString()},Map.of("SKILLMATCH_SNAPSHOT_PIN","bad")));
    }

    static int count(Statement st,String condition) throws SQLException {
        try (var rs=st.executeQuery("SELECT COUNT(*) FROM "+condition)) {
            assertTrue(rs.next());
            return rs.getInt(1);
        }
    }

    @Test
    void isolatedAttributionHoldAtomicRollbackAndReplay() throws Exception {
        DbFixture.ensureReady();
        try (var c=DbFixture.manager().getConnection();var st=c.createStatement()) {
            DbFixture.guard(c);
            for(String file: new String[]{"intake-v1.sql","intake-snapshot-v1.sql"}) {
                try(var input=CuratedMainTest.class.getResourceAsStream("/sql/"+file)) {
                    assertNotNull(input);
                    for(String sql:new String(input.readAllBytes(),UTF_8).replaceAll("(?m)^--.*$","").split(";"))
                        if(!sql.isBlank()) st.execute(sql);
                }
            }
            int published=count(st,"jobs");
            var p=capture(sample(row + "," + row.replace("abc","def").replace("null","\""+date.minusDays(1)+"\"")));
            String where=" WHERE payload_sha256='"+p.payload()+"'";
            try {
                assertEquals("STAGED_RESEARCH_ONLY",stage(c,p));
                assertEquals("ALREADY_STAGED",stage(c,p));
                assertEquals(0,count(st,"intake_review_queue"+where));
                assertEquals(2,count(st,"snapshot_research"+where+" AND scope='PRIVATE_RESEARCH_ONLY'"));
                assertEquals(1,count(st,"snapshot_research"+where+" AND timing='DEADLINE_UNKNOWN'"));
                assertEquals(1,count(st,"snapshot_research"+where+" AND timing='DEADLINE_DAY_OR_PAST'"));
                st.executeUpdate("INSERT INTO snapshot_hold VALUES ('"+p.payload()+"','abc','INCOMPLETE')");
                assertEquals(1,count(st,"snapshot_research"+where));
                var collision=capture(sample(row.replace("abc","xyz")));
                assertThrows(SQLException.class,()->stage(c,collision));
                assertEquals(0,count(st,"snapshot_rights WHERE payload_sha256='"+collision.payload()+"'"));
                assertEquals(published,count(st,"jobs"));
                st.executeUpdate("UPDATE snapshot_rights SET approved_through=UTC_DATE()-INTERVAL 1 DAY"+where);
                assertEquals(0,count(st,"snapshot_research"+where));
                assertThrows(SQLException.class,()->stage(c,p));
            } finally {
                DbFixture.guard(c);
                st.executeUpdate("DELETE FROM snapshot_hold"+where);
                st.executeUpdate("DELETE FROM snapshot_dates"+where);
                st.executeUpdate("DELETE FROM snapshot_rights"+where);
                st.executeUpdate("DELETE FROM intake_job WHERE run_id IN (SELECT id FROM intake_run"+where+")");
                st.executeUpdate("DELETE FROM intake_run"+where);
            }
        }
    }
}
