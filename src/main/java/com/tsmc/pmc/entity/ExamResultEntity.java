package com.tsmc.pmc.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "EPMM_PM_CERTIFY_EXAM_RESULT")
@SequenceGenerator(name = "exam_result_seq", sequenceName = "EPMM_PM_CERT_EXAM_RES_SEQ", allocationSize = 50)
@Getter
@Setter
@NoArgsConstructor
public class ExamResultEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "exam_result_seq")
    @Column(name = "ID")
    private Long id;

    @Column(name = "TSMC_ACCT_NAME", nullable = false, length = 32)
    private String tsmcAcctName;

    @Column(name = "GMP_TYPE_NAME", nullable = false, length = 32)
    private String gmpTypeName;

    @Column(name = "PRDCTY_FUNCTION", nullable = false, length = 64)
    private String prdctyFunction;

    @Column(name = "FORM_NO", nullable = false, length = 32)
    private String formNo;

    @Column(name = "SCORE", nullable = false)
    private Integer score;

    @Column(name = "EXAM_TIME", nullable = false)
    private Instant examTime;

    @Column(name = "SIGN_OFF_STATUS", length = 16)
    private String signOffStatus;

    @Column(name = "UPDATE_USER", length = 64)
    private String updateUser;

    @Column(name = "UPDATE_TIME")
    private Instant updateTime;
}