package com.tsmc.pmc.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Exam domain rules. Single source of the passing score — consumed by
 * ExamResultWriter (Java) and bound into the qualification native query
 * (CertifiedUserRepository) as :passingScore.
 */
@ConfigurationProperties(prefix = "app.exam")
public record ExamProperties(@DefaultValue("80") int passingScore) { }
