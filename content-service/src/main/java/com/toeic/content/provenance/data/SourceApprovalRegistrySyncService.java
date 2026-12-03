package com.toeic.content.provenance.data;

import com.toeic.content.data.persistence.ContentSource;
import com.toeic.content.data.persistence.ContentSourceRepository;
import com.toeic.content.provenance.adapters.SourceApprovalRegistryLoader;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Service;

@Service
public class SourceApprovalRegistrySyncService {
    public static final String DEFAULT_REGISTRY_RESOURCE = "evo/source-approval-registry.json";

    private final ContentSourceRepository contentSourceRepository;
    private final SourceApprovalRegistryLoader loader;

    public SourceApprovalRegistrySyncService(ContentSourceRepository contentSourceRepository) {
        this.contentSourceRepository = contentSourceRepository;
        this.loader = new SourceApprovalRegistryLoader();
    }

    @PostConstruct
    public void syncDefaultOnStartup() {
        SourceApprovalRegistry registry = loader.loadFromClasspath(DEFAULT_REGISTRY_RESOURCE);
        sync(registry);
    }

    public void sync(SourceApprovalRegistry registry) {
        if (registry == null || registry.entries().isEmpty()) {
            return;
        }
        for (SourceApprovalEntry entry : registry.entries()) {
            contentSourceRepository.upsert(toContentSource(entry));
        }
    }

    private ContentSource toContentSource(SourceApprovalEntry entry) {
        return new ContentSource(
                entry.compositeSourceId(),
                entry.sourceId(),
                entry.kind().name(),
                "",
                entry.revision(),
                entry.approvedAt(),
                entry.licenseSpdx(),
                entry.licenseTextSha256(),
                entry.attributionRequired() ? "REQUIRED" : "NONE",
                entry.approvalRef(),
                entry.approvedAt()
        );
    }
}
