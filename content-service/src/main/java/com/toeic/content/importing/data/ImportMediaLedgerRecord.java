package com.toeic.content.importing.data;

import com.toeic.content.importing.core.ImportMediaState;
import java.util.UUID;

public record ImportMediaLedgerRecord(
        UUID importId,
        String ref,
        String sha256,
        String finalName,
        ImportMediaState state,
        long fenceToken
) {}
