package com.tsmc.pmc.dto.examcfg;

/**
 * Interface projection ??Hibernate fills in the getters from native query column aliases.
 * Note that configuredFlag is 'Y'/'N' here; the service maps to boolean for the DTO.
 */
public interface AvailableExamFormView {
    String getGmpTypeName();
    String getPrdctyFunction();
    String getFormNo();
    String getConfiguredFlag();
}