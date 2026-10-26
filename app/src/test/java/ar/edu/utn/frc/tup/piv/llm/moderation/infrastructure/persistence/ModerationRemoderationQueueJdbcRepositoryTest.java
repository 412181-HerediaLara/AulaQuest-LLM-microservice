package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.persistence;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RemoderationWorkItem;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * H06-01: el repositorio de la cola encola, reclama con SKIP LOCKED, y marca DONE/FAILED o difiere
 * reintento. Verifica el SQL y el mapeo de filas (candidate + context_json).
 */
class ModerationRemoderationQueueJdbcRepositoryTest {

    private JdbcTemplate jdbc;
    private ModerationRemoderationQueueJdbcRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcTemplate.class);
        repository = new ModerationRemoderationQueueJdbcRepository(jdbc, new ObjectMapper());
    }

    @Test
    void enqueueInsertsCandidateAndSerializedContext() {
        RemoderationWorkItem item = new RemoderationWorkItem(0, "msg-1", new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "sos un pelotudo", List.of(new ContextMessage(-2, "alumno-2", "que onda")), 0);

        repository.enqueue(item);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(anyString(), captor.capture(), captor.capture(), captor.capture(), captor.capture(), captor.capture(), captor.capture(),
            captor.capture(), captor.capture());
        var values = captor.getAllValues();
        assertThat(values.get(0)).isEqualTo("msg-1");
        assertThat(values.get(1)).isEqualTo("curso-42");
        assertThat(values.get(2)).isEqualTo("alumno-1");
        assertThat(values.get(3)).isEqualTo("sos un pelotudo");
        assertThat(values.get(4)).isEqualTo("[{\"position\":-2,\"senderId\":\"alumno-2\",\"text\":\"que onda\"}]");
        assertThat(values.get(5)).isEqualTo(0);
    }

    /** MOD-H14: la prioridad pedida llega al INSERT. */
    @Test
    void enqueueWithPriorityStoresIt() {
        RemoderationWorkItem item = new RemoderationWorkItem(0, "msg-2", new RemoderationWorkItem.Origin("curso-42", "alumno-1"), "me quiero matar", List.of(), 0);

        repository.enqueue(item, 1);

        ArgumentCaptor<Object> captor = ArgumentCaptor.forClass(Object.class);
        verify(jdbc).update(anyString(), captor.capture(), captor.capture(), captor.capture(), captor.capture(), captor.capture(), captor.capture(),
            captor.capture(), captor.capture());
        assertThat(captor.getAllValues().get(5)).isEqualTo(1);
    }

    @Test
    void claimNextMapsRowsFromQueue() throws Exception {
        when(jdbc.query(anyString(), any(RowMapper.class), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(List.of());

        OffsetDateTime now = OffsetDateTime.now();
        when(jdbc.query(anyString(), any(RowMapper.class), org.mockito.ArgumentMatchers.eq(5)))
                .thenAnswer(inv -> {
                    RowMapper<RemoderationWorkItem> mapper = inv.getArgument(1);
                    ResultSet rs = mock(ResultSet.class);
                    when(rs.getLong("id")).thenReturn(1L);
                    when(rs.getString("message_id")).thenReturn("msg-1");
                    when(rs.getString("course_id")).thenReturn("curso-42");
                    when(rs.getString("sender_id")).thenReturn("alumno-1");
                    when(rs.getString("candidate")).thenReturn("sos un pelotudo");
                    when(rs.getString("context_json")).thenReturn("[{\"position\":-1,\"senderId\":\"alumno-2\",\"text\":\"y vos\"}]");
                    when(rs.getInt("attempts")).thenReturn(0);
                    when(rs.getTimestamp("enqueued_at")).thenReturn(java.sql.Timestamp.valueOf(java.time.LocalDateTime.now()));
                    return List.of(mapper.mapRow(rs, 1));
                });

        var items = repository.claimNext(5);

        assertThat(items).hasSize(1);
        assertThat(items.get(0).messageId()).isEqualTo("msg-1");
        assertThat(items.get(0).candidate()).isEqualTo("sos un pelotudo");
        assertThat(items.get(0).context()).hasSize(1);
        assertThat(items.get(0).context().get(0).position()).isEqualTo(-1);
    }

    @Test
    void markDoneAndMarkFailedAndScheduleRetryUseId() {
        repository.markDone(7);
        repository.markFailed(8);
        repository.scheduleRetry(9, 5000);

        verify(jdbc).update(anyString(), org.mockito.ArgumentMatchers.eq(7L));
        verify(jdbc).update(anyString(), org.mockito.ArgumentMatchers.eq(8L));
        verify(jdbc).update(anyString(), org.mockito.ArgumentMatchers.eq(5.0), org.mockito.ArgumentMatchers.eq(9L));
    }

    @Test
    void pendingCountReturnsZeroWhenNull() {
        when(jdbc.queryForObject(anyString(), org.mockito.ArgumentMatchers.eq(Long.class)))
                .thenReturn(null);
        assertThat(repository.pendingCount()).isZero();
    }

    @Test
    void pendingCountReturnsValue() {
        when(jdbc.queryForObject(anyString(), org.mockito.ArgumentMatchers.eq(Long.class)))
                .thenReturn(3L);
        assertThat(repository.pendingCount()).isEqualTo(3L);
    }

    @Test
    void findExpiredListsOldPendingJobsWithoutTouchingThem() {
        when(jdbc.queryForList(anyString(), org.mockito.ArgumentMatchers.eq(String.class), org.mockito.ArgumentMatchers.eq(86400.0)))
                .thenReturn(java.util.List.of("m-1", "m-2", "m-3"));

        assertThat(repository.findExpired(java.time.Duration.ofHours(24))).containsExactly("m-1", "m-2", "m-3");

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).queryForList(sql.capture(), org.mockito.ArgumentMatchers.eq(String.class), org.mockito.ArgumentMatchers.eq(86400.0));
        assertThat(sql.getValue()).contains("SELECT message_id", "status = 'PENDING'").doesNotContain("UPDATE");
    }

    @Test
    void expireFailsOneOldPendingJobAndForgetsItsText() {
        when(jdbc.update(anyString(), org.mockito.ArgumentMatchers.eq("m-1"), org.mockito.ArgumentMatchers.eq(86400.0))).thenReturn(1);

        assertThat(repository.expire("m-1", java.time.Duration.ofHours(24))).isTrue();

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).update(sql.capture(), org.mockito.ArgumentMatchers.eq("m-1"), org.mockito.ArgumentMatchers.eq(86400.0));
        assertThat(sql.getValue()).contains("status = 'FAILED'", "candidate = ''", "context_json = NULL",
                "message_id = ?", "status = 'PENDING'");
    }

    /** A job another worker already closed is not expired again. */
    @Test
    void expireReportsFalseWhenTheJobIsNoLongerPending() {
        when(jdbc.update(anyString(), org.mockito.ArgumentMatchers.eq("m-1"), org.mockito.ArgumentMatchers.eq(86400.0))).thenReturn(0);

        assertThat(repository.expire("m-1", java.time.Duration.ofHours(24))).isFalse();
    }

    /** Must fail if a closed job can be reopened or re-closed: the guard keeps FAILED/DONE terminal. */
    @Test
    void markersOnlyActOnPendingJobs() {
        repository.markDone(7);
        repository.markFailed(8);
        repository.scheduleRetry(9, 5000);

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, org.mockito.Mockito.times(3)).update(sql.capture(), any(Object[].class));
        assertThat(sql.getAllValues()).allSatisfy(s -> assertThat(s).contains("status = 'PENDING'"));
    }
}
