package com.dgut.skillmatch.intake;

import com.dgut.skillmatch.DbFixture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;

import static com.dgut.skillmatch.intake.SourceIndexMain.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class SourceIndexTest {
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    private final String url = "https://example.org/careers/" + UUID.randomUUID();
    private final String sample = """
            {"url":"%s","source":"示例企业","title":"测试岗位","sector":"INTERNET",
             "kind":"POSITION","status":"OPEN","checked_at":"%s","deadline":"%s","note":"示例期限"}
            """.formatted(url,now,LocalDate.ofInstant(now, ZoneOffset.ofHours(8)).plusDays(4));

    private byte[] rows(String... values) {
        return ("["+String.join(",",values)+"]").getBytes(UTF_8);
    }

    @Test
    void dedupIsConservativeAndRejectsConflictingMetadata() throws Exception {
        var same=sample.replace("example.org","EXAMPLE.org:443");
        assertEquals(1,parse(rows(sample,same),now).size());
        assertEquals(2,parse(rows(sample,sample.replace(url,url+"#item2")),now).size());
        assertEquals(2,parse(rows(sample,sample.replace(url,url+"?id=other")),now).size());
        assertThrows(IllegalArgumentException.class,()->parse(rows(sample,same.replace("OPEN","CLOSED")),now));
    }

    @Test
    void notAJobPublisherAndNoPersonalContactFields() {
        for (String invalid:new String[]{sample.replace("POSITION","CHANNEL"),
                sample.replace("OPEN","PUBLISHED"),sample.replace("测试岗位","a@example.org"),
                sample.replace("测试岗位","月薪5000"),sample.replace("测试岗位","138 1234 5678"),
                sample.replace("INTERNET","MISC"),sample.replace("deadline","salary"),
                sample.replace("example.org","127.0.0.1"),sample.replace("example.org","a.localhost"),
                sample.replace("example.org","10.0.0.1"),sample.replace("example.org","talent.baidu.com.example.org"),
                sample.replace("https://","http://"),sample.replace(url,url+"?access_token=bad"),
                sample.replace(url,url+"#jobs?utm_source=a"),sample.replace(url,"https://a@other.example.org/"),
                sample.replace(now.toString(),now.plusSeconds(120).toString()),
                sample.replace(now.toString(),now.minus(73,ChronoUnit.HOURS).toString()),
                sample.replaceFirst("\"deadline\":\"[^\"]+\"","\"deadline\":null")}) {
            assertThrows(IllegalArgumentException.class,()->parse(rows(invalid),now),invalid);
        }
        assertThrows(IllegalArgumentException.class,()->parse(rows(),now));
        assertThrows(IllegalArgumentException.class,()->parse(rows(java.util.Collections.nCopies(201,sample)
                .toArray(String[]::new)),now));
    }

    @Test
    void previewIsOfflineAndStageRequiresPin(@TempDir Path temp) throws Exception {
        String filename = Files.write(temp.resolve("list.json"),rows(sample)).toString();
        assertEquals(0,run(new String[]{"--check",filename}, Map.of()));
        assertEquals(2,run(new String[]{"--index",filename}, Map.of("SKILLMATCH_SOURCES_PIN","wrong")));
    }

    @Test
    void officialArchiveDoesNotOpenArbitraryUrlsOrExtendFreshness() throws Exception {
        var checked = Instant.parse("2026-12-16T01:49:42Z");
        try (var stream = getClass().getResourceAsStream("/intake/jiachen-references.json")) {
            assertNotNull(stream);
            byte[] raw = stream.readAllBytes();
            assertEquals(archivedReferences(), parse(raw,checked));
            assertThrows(IllegalArgumentException.class, () -> parse(raw,checked.plus(73, ChronoUnit.HOURS)));
        }
        String entry = "https://weloveinterns.org/positions/#H178";
        assertEquals(entry,normalize(entry));
        for (String invalid : new String[]{entry + "?token=a", entry + "/next",
                entry.replace("org/","org.example.com/"), entry.replace("/positions/","/other/")}) {
            assertThrows(IllegalArgumentException.class, () -> normalize(invalid));
        }
        assertThrows(IllegalArgumentException.class, () -> parse(rows(sample.replace(url,entry)), now));
    }

    @Test
    void replayAndMonotonicLatestObservationStaySeparateFromJobs() throws Exception {
        DbFixture.ensureReady();
        try (var c=DbFixture.manager().getConnection(); var s=c.createStatement()) {
            DbFixture.guard(c);
            try (var file = SourceIndexTest.class.getResourceAsStream("/sql/source-index-v1.sql")) {
                assertNotNull(file);
                for (String sql:new String(file.readAllBytes(),UTF_8).replaceAll("(?m)^--.*$","").split(";")) {
                    if (!sql.isBlank()) s.execute(sql);
                }
            }
            // Exercise the actual archived edition in a guarded test schema, not the live CLI.
            var refs = archivedReferences();
            String archive = " WHERE source_url LIKE 'https://weloveinterns.org/positions/#%'"
                    + " AND checked_utc='2026-12-16 01:49:42'";
            assertEquals(0,CuratedMainTest.count(s,"source_observation"+archive));
            int before = CuratedMainTest.count(s,"jobs");
            long references = (long)summary(c).get("uniqueLinks");
            try {
                assertEquals(13,index(c,refs));
                assertEquals(0,index(c,refs));
                assertEquals(13,CuratedMainTest.count(s,"source_observation"+archive
                        +" AND observed_status='UNKNOWN' AND deadline_cn IS NULL"));
                assertEquals(references+13,summary(c).get("uniqueLinks"));
                assertEquals(before,CuratedMainTest.count(s,"jobs"));
            } finally {
                DbFixture.guard(c);
                s.executeUpdate("DELETE FROM source_observation"+archive);
            }
            var first=parse(rows(sample),now);
            var newer=parse(rows(sample.replace(now.toString(),now.plusSeconds(1).toString())
                    .replace("OPEN","CLOSED")),now.plusSeconds(1));
            var duplicate=sample.replace("OPEN","UNKNOWN");
            String filter=" WHERE source_url='"+url+"'";
            int jobs=CuratedMainTest.count(s,"jobs");
            try {
                assertEquals(1,index(c,first));
                assertEquals(0,index(c,first));
                assertEquals(1,CuratedMainTest.count(s,"source_index"+filter+" AND timing='WINDOW_LISTED'"));
                assertEquals(references+1,summary(c).get("uniqueLinks"));
                var snapshot = list(c,"INTERNET");
                assertEquals("REFERENCE_ONLY",snapshot.get("scope"));
                assertTrue(snapshot.get("references").toString().contains(url));
                assertFalse(list(c,"MANUFACTURING").get("references").toString().contains(url));
                assertEquals(1,index(c,newer));
                assertEquals(0,index(c,first));
                assertEquals(1,CuratedMainTest.count(s,"source_index"+filter+" AND timing='CLOSED' AND scope='REFERENCE_ONLY'"));
                assertThrows(SQLException.class,()->index(c,parse(rows(duplicate),now)));
                assertEquals(2,CuratedMainTest.count(s,"source_observation"+filter));
                assertEquals(references+1,summary(c).get("uniqueLinks"));
                assertEquals(jobs,CuratedMainTest.count(s,"jobs"));
            } finally {
                DbFixture.guard(c);
                s.executeUpdate("DELETE FROM source_observation"+filter);
            }
        }
    }
}
