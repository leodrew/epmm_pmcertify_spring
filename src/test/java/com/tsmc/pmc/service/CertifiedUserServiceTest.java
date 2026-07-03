package com.tsmc.pmc.service;

import com.tsmc.pmc.common.RecordCharsetDecoder;
import com.tsmc.pmc.config.ExamProperties;
import com.tsmc.pmc.dto.user.GroupCertification;
import com.tsmc.pmc.dto.user.GroupUserCertificationView;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.JdbcMetrics;
import com.tsmc.pmc.metrics.QualificationMetrics;
import com.tsmc.pmc.repository.CertifiedUserRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataRetrievalFailureException;

import java.nio.charset.Charset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CertifiedUserServiceTest {

    @Mock CertifiedUserRepository repo;

    private CertifiedUserService service() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        return new CertifiedUserService(repo,
                new RecordCharsetDecoder(),
                new QualificationMetrics(registry),
                new JdbcMetrics(registry),
                new ExamProperties(80));
    }

    /** Simple stub of the native-query interface projection. */
    private static GroupUserCertificationView view(String gmp, String func, String emplId,
                                                   String acct, String chnsName, boolean certified) {
        byte[] ms950 = chnsName.getBytes(Charset.forName("MS950"));
        return new GroupUserCertificationView() {
            @Override public String getGmpTypeName() { return gmp; }
            @Override public String getPrdctyFunction() { return func; }
            @Override public String getEmplId() { return emplId; }
            @Override public String getTsmcAcctName() { return acct; }
            @Override public byte[] getEmplChnsName() { return ms950; }
            @Override public Boolean getIsCertified() { return certified; }
        };
    }

    @Test
    void groupsRowsByGmpAndFunction_andDecodesMs950Name() {
        when(repo.findGroupCertificationsForSection(any(), any(), any(), anyInt()))
                .thenReturn(List.of(
                        view("GMP01", "F-LITHO-01", "T1", "ALICE", "王小明", true),
                        view("GMP01", "F-LITHO-01", "T2", "BOB", "李大同", false),
                        view("GMP02", "F-ETCH-01", "T1", "ALICE", "王小明", true)));

        List<GroupCertification> result =
                service().findGroupCertificationsForSection("S1", null, null);

        assertThat(result).hasSize(2);
        assertThat(result.get(0).gmpTypeName()).isEqualTo("GMP01");
        assertThat(result.get(0).userList()).hasSize(2);
        assertThat(result.get(0).userList().get(0).emplChnsName()).isEqualTo("王小明");
        assertThat(result.get(0).userList().get(1).isCertified()).isFalse();
        assertThat(result.get(1).gmpTypeName()).isEqualTo("GMP02");
    }

    @Test
    void nullChineseName_normalizedToEmptyString_notOmitted() {
        GroupUserCertificationView v = new GroupUserCertificationView() {
            @Override public String getGmpTypeName() { return "GMP01"; }
            @Override public String getPrdctyFunction() { return "F1"; }
            @Override public String getEmplId() { return "T9"; }
            @Override public String getTsmcAcctName() { return "SVC"; }
            @Override public byte[] getEmplChnsName() { return null; }
            @Override public Boolean getIsCertified() { return false; }
        };
        when(repo.findGroupCertificationsForSection(any(), any(), any(), anyInt()))
                .thenReturn(List.of(v));

        List<GroupCertification> result =
                service().findGroupCertificationsForSection("S1", null, null);

        assertThat(result.get(0).userList().get(0).emplChnsName()).isEmpty();
    }

    @Test
    void infrastructureFailure_propagatesAsDataAccessException_not422Business() {
        when(repo.findGroupCertificationsForSection(any(), any(), any(), anyInt()))
                .thenThrow(new DataRetrievalFailureException("ORA-00942"));

        assertThatThrownBy(() -> service().findGroupCertificationsForSection("S1", null, null))
                .isInstanceOf(DataAccessException.class)
                .isNotInstanceOf(BusinessException.class);
    }
}
