package com.jiakao.ydt.compliance.dto;

import java.util.List;

public record ConsentStatusVO(
        boolean gateEnforced,
        boolean seededInDb,
        boolean pendingRequired,
        List<LegalDocumentVO> pendingDocuments,
        List<LegalDocumentVO> currentDocuments,
        List<ConsentLogVO> recentLogs
) {
}
