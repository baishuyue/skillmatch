package com.dgut.skillmatch.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 一次记录对应一个完整快照；以自增 id 而非可能相同的记录时间标识版本。 */
public record ApplicationEvent(long id, long jobId, String title, String company,
                               String city, JobStatus jobStatus, ApplicationStage stage,
                               LocalDate followUpOn, String note, LocalDateTime createdAt) {
    public boolean due(LocalDate today) {
        return !stage.finished() && followUpOn != null && !followUpOn.isAfter(today);
    }
}
