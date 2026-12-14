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
                var snapshot = list(c,"INTERNET");
                assertEquals("REFERENCE_ONLY",snapshot.get("scope"));
                assertTrue(snapshot.get("references").toString().contains(url));
                assertFalse(list(c,"MANUFACTURING").get("references").toString().contains(url));
                assertEquals(1,index(c,newer));
                assertEquals(0,index(c,first));
                assertEquals(1,CuratedMainTest.count(s,"source_index"+filter+" AND timing='CLOSED' AND scope='REFERENCE_ONLY'"));
                assertThrows(SQLException.class,()->index(c,parse(rows(duplicate),now)));
                assertEquals(2,CuratedMainTest.count(s,"source_observation"+filter));
                assertEquals(jobs,CuratedMainTest.count(s,"jobs"));
            } finally {
                DbFixture.guard(c);
                s.executeUpdate("DELETE FROM source_observation"+filter);
            }
        }
    }
}
