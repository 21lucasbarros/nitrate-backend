package com.lucasbarros.nitrate.dto;

import com.lucasbarros.nitrate.entities.Report;

import java.time.Instant;

/** denúncia no painel de admin: quem denunciou, quem foi denunciado e a cópia do que foi denunciado */
public record AdminReportDTO(Long id, String type, Long targetId, String reason, String details, String snapshot,
                             String path, String status, Instant createdAt, Instant resolvedAt,
                             UserSummaryDTO reporter, UserSummaryDTO reportedUser) {

    public AdminReportDTO(Report r) {
        this(r.getId(), r.getTargetType().name(), r.getTargetId(), r.getReason().name(), r.getDetails(),
                r.getSnapshot(), r.getPath(), r.getStatus().name(), r.getCreatedAt(), r.getResolvedAt(),
                new UserSummaryDTO(r.getReporter()), new UserSummaryDTO(r.getReportedUser()));
    }
}
