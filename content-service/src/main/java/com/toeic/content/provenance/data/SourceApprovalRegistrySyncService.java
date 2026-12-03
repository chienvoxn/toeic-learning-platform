package com.toeic.content.provenance.data;

import com.toeic.content.data.persistence.ContentSource;
import com.toeic.content.data.persistence.ContentSourceRepository;
import com.toeic.content.provenance.adapters.SourceApprovalRegistryLoader;
import com.toeic.content.provenance.core.SourceApprovalEntry;
import com.toeic.content.provenance.core.SourceApprovalRegistry;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class SourceApprovalRegistrySyncService {
    public static final String DEFAULT_REGISTRY_RESOURCE = "evo/source-approval-registry.json";

    private final ContentSourceRepository contentSourceRepository;
    private final TransactionTemplate transactionTemplate;
    private final SourceApprovalRegistryLoader loader;
    private final ObjectProvider<SourceApprovalRegistry> registryProvider;

    public SourceApprovalRegistrySyncService(
            ContentSourceRepository contentSourceRepository,
            TransactionTemplate transactionTemplate
    ) {
        this(contentSourceRepository, transactionTemplate, null);
    }

    @Autowired
    public SourceApprovalRegistrySyncService(
            ContentSourceRepository contentSourceRepository,
            TransactionTemplate transactionTemplate,
            ObjectProvider<SourceApprovalRegistry> registryProvider
    ) {
        this.contentSourceRepository = contentSourceRepository;
        this.transactionTemplate = transactionTemplate;
        this.loader = new SourceApprovalRegistryLoader();
        this.registryProvider = registryProvider;
    }

    @PostConstruct
    public void syncDefaultOnStartup() {
        SourceApprovalRegistry registry = registryProvider != null ? registryProvider.getIfAvailable() : null;
        if (registry == null) {
            registry = loader.loadFromClasspath(DEFAULT_REGISTRY_RESOURCE);
        }
        sync(registry);
    }

    public void sync(SourceApprovalRegistry registry) {
        if (registry == null || registry.entries().isEmpty()) {
            return;
        }
        transactionTemplate.executeWithoutResult(status -> {
            for (SourceApprovalEntry entry : registry.entries()) {
                contentSourceRepository.upsert(toContentSource(entry));
            }
        });
    }

    private ContentSource toContentSource(SourceApprovalEntry entry) {
        return new ContentSource(
                entry.compositeSourceId(),
                entry.sourceId(),
                entry.kind().name(),
                "",
                entry.revision(),
                entry.approvedAt(),
                entry.licenseSpdx() != null ? entry.licenseSpdx() : "",
                entry.licenseTextSha256() != null ? entry.licenseTextSha256() : "",
                entry.attributionRequired() ? "REQUIRED" : "NONE",
                entry.approvalRef() != null ? entry.approvalRef() : "",
                entry.approvedAt()
        );
    }
}
