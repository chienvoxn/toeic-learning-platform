package com.toeic.content.provenance.core;

public record PackageSourceDeclaration(
        String sourceId,
        String revision,
        ResourceKind resourceKind,
        String licenseSpdx,
        SourceKind kind,
        String approvalRef,
        Boolean attributionRequired,
        Boolean thirdParty,
        String licenseTextSha256
) {}
