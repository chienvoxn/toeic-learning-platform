package com.toeic.content.importing.data;

import com.toeic.content.importing.core.ImportResultKind;
import com.toeic.content.importing.core.ImportResultState;
import java.util.UUID;

public record ImportJobResultRecord(
        UUID importId,
        int position,
        ImportResultKind resultKind,
        UUID resultId,
        ImportResultState state,
        String title,
        String lastKnownStatus
) {}
