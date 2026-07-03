package com.tsmc.pmc.service;

import com.tsmc.pmc.common.RecordCharsetDecoder;
import com.tsmc.pmc.config.ExamProperties;
import com.tsmc.pmc.dto.user.CertifiedUserRow;
import com.tsmc.pmc.dto.user.GroupCertification;
import com.tsmc.pmc.dto.user.GroupUserCertificationView;
import com.tsmc.pmc.exception.BusinessException;
import com.tsmc.pmc.metrics.JdbcMetrics;
import com.tsmc.pmc.metrics.QualificationMetrics;
import com.tsmc.pmc.metrics.Tracked;
import com.tsmc.pmc.repository.CertifiedUserRepository;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@Transactional(readOnly = true)              // v23 §12
public class CertifiedUserService {

    private static final int FETCH_SIZE = 500;     // override per v23 §11.2 — large result sets

    private final CertifiedUserRepository repo;
    private final RecordCharsetDecoder decoder;
    private final QualificationMetrics qualMetrics;
    private final JdbcMetrics jdbcMetrics;
    private final ExamProperties examProperties;

    public CertifiedUserService(CertifiedUserRepository repo,
                                RecordCharsetDecoder decoder,
                                QualificationMetrics qualMetrics,
                                JdbcMetrics jdbcMetrics,
                                ExamProperties examProperties) {
        this.repo = repo;
        this.decoder = decoder;
        this.qualMetrics = qualMetrics;
        this.jdbcMetrics = jdbcMetrics;
        this.examProperties = examProperties;
    }

    /**
     * v18 — section-driven hierarchical view.
     * v21 — emplChnsName arrives as byte[] (UTL_RAW.CAST_TO_RAW), decoded here via @CharsetDecode("MS950").
     * v23 — dedicated timer + row counter + JDBC metric.
     */
    @Tracked
    public List<GroupCertification> findGroupCertificationsForSection(
            String sectId, String gmpTypeName, String prdctyFunction) {

        Timer.Sample sample = Timer.start();
        String outcome = "success";
        try {
            // 1. fetch flat — one row per (gmp, function, user) triple
            List<GroupUserCertificationView> rows = repo.findGroupCertificationsForSection(
                    sectId, gmpTypeName, prdctyFunction, examProperties.passingScore());

            jdbcMetrics.recordFetch(rows.size(), FETCH_SIZE);
            qualMetrics.rowsReturned().increment(rows.size());

            // 2. decode bytes -> Strings via the v20/v21 reflective decoder
            //    The view returns emplChnsName as byte[]; the row record's component
            //    is annotated @CharsetDecode("MS950") so the decoder knows the codec.
            //    Other view fields (emplId, tsmcAcctName, isCertified) are passed through.
            List<DecodedRow> decoded = rows.stream().map(v -> new DecodedRow(
                    v.getGmpTypeName(),
                    v.getPrdctyFunction(),
                    new CertifiedUserRow(
                            v.getEmplId(),
                            v.getTsmcAcctName(),
                            // The decoder reads byte[] from the view, decodes to String:
                            decodeChnsName(v.getEmplChnsName()),
                            v.getIsCertified()))).toList();

            // 3. group by (gmpTypeName, prdctyFunction) preserving SQL order
            Map<GroupKey, List<CertifiedUserRow>> grouped = new LinkedHashMap<>();
            for (DecodedRow r : decoded) {
                grouped.computeIfAbsent(new GroupKey(r.gmp, r.func), k -> new java.util.ArrayList<>())
                        .add(r.user);
            }

            List<GroupCertification> result = grouped.entrySet().stream()
                    .map(e -> new GroupCertification(e.getKey().gmp, e.getKey().func, e.getValue()))
                    .toList();

            qualMetrics.groupsReturned().increment(result.size());
            return result;
        } catch (RuntimeException e) {
            outcome = "failed";
            throw e;   // infrastructure failures must surface as 500, not 422 (spec D3)
        } finally {
            sample.stop(qualMetrics.queryTimer(outcome));
        }
    }

    /**
     * Direct decode for the single field. Equivalent to the reflective decoder for one component;
     * shown explicitly here so the call site is readable. To switch to the fully-reflective path,
     * call decoder.transform(view, CertifiedUserRow.class, ...) instead.
     */
    private String decodeChnsName(byte[] raw) {
        if (raw == null || raw.length == 0) return "";
        return new String(raw, java.nio.charset.Charset.forName("MS950"));
    }

    // ---------- Helpers ----------

    private record DecodedRow(String gmp, String func, CertifiedUserRow user) {}
    private record GroupKey(String gmp, String func) {}
}