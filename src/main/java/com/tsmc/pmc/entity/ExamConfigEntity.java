package com.tsmc.pmc.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "EPMM_PM_CERTIFY_EXAM_CFG")
@IdClass(ExamConfigEntity.ExamConfigId.class)
@Getter
@Setter
@NoArgsConstructor
public class ExamConfigEntity {

    @Id
    @Column(name = "GMP_TYPE_NAME", nullable = false, length = 32)
    private String gmpTypeName;

    @Id
    @Column(name = "PRDCTY_FUNCTION", nullable = false, length = 64)
    private String prdctyFunction;

    @Id
    @Column(name = "FORM_NO", nullable = false, length = 32)
    private String formNo;

    @Column(name = "IS_EXAM_FORM", nullable = false)
    private Boolean isExamForm = true;

    @Column(name = "STATUS", nullable = false, length = 16)
    private String status = "ACTIVE";

    @Column(name = "UPDATE_USER", length = 64)
    private String updateUser;

    @Column(name = "UPDATE_TIME")
    private Instant updateTime;

    public static class ExamConfigId implements Serializable {
        private String gmpTypeName;
        private String prdctyFunction;
        private String formNo;

        public ExamConfigId() {}

        public ExamConfigId(String gmpTypeName, String prdctyFunction, String formNo) {
            this.gmpTypeName = gmpTypeName;
            this.prdctyFunction = prdctyFunction;
            this.formNo = formNo;
        }

        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof ExamConfigId other)) return false;
            return Objects.equals(gmpTypeName, other.gmpTypeName)
                && Objects.equals(prdctyFunction, other.prdctyFunction)
                && Objects.equals(formNo, other.formNo);
        }

        @Override public int hashCode() {
            return Objects.hash(gmpTypeName, prdctyFunction, formNo);
        }
    }
}