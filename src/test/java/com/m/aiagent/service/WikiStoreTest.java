package com.m.aiagent.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.m.aiagent.model.WikiDraft;
import com.m.aiagent.model.WikiPage;
import com.m.aiagent.model.WikiRule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WikiStoreTest {

    @TempDir
    Path tempDir;

    private WikiStore newStore() {
        return new WikiStore(tempDir.toString(), new ObjectMapper());
    }

    @Test
    void saveAndLoadRoundTrip() {
        WikiStore store = newStore();
        WikiPage page = new WikiPage("CUST-A", "rules", 3, "verified", "2026-12-21T10:00:00",
                List.of("a.txt", "b.md"),
                List.of(new WikiRule("R001", "编号规则", "任务单号 A+8位日期+5位流水\n第二行", "verified", "b.md"),
                        new WikiRule("R002", "印章约定", "电子单免印章", "draft", "a.txt")),
                List.of("责任单位：现有=甲公司，碎片=乙公司"));

        store.save(page);

        assertThat(store.load("CUST-A", "rules")).isEqualTo(page);
    }

    @Test
    void loadMissingReturnsEmptyPage() {
        WikiPage page = newStore().load("CUST-A", "rules");

        assertThat(page.version()).isZero();
        assertThat(page.rules()).isEmpty();
        assertThat(page.conflicts()).isEmpty();
    }

    @Test
    void deleteRemovesPage() {
        WikiStore store = newStore();
        store.save(new WikiPage("CUST-A", "rules", 1, "verified", "", List.of(), List.of(), List.of()));

        store.delete("CUST-A", "rules");

        assertThat(store.load("CUST-A", "rules").version()).isZero();
    }

    @Test
    void rejectsPathTraversal() {
        WikiStore store = newStore();

        assertThatThrownBy(() -> store.load("../etc", "rules"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.load("CUST-A", "../x"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.loadObservations("../etc"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void observationsAppendAndCapAtFifty() {
        WikiStore store = newStore();
        for (int i = 1; i <= 55; i++) {
            store.appendObservation("CUST-A", "观察" + i);
        }

        List<String> observations = store.loadObservations("CUST-A");
        assertThat(observations).hasSize(50);
        assertThat(observations.get(0)).isEqualTo("观察6");
        assertThat(observations.get(49)).isEqualTo("观察55");

        store.clearObservations("CUST-A");
        assertThat(store.loadObservations("CUST-A")).isEmpty();
    }

    @Test
    void draftsJsonRoundTripAndEmptyDeletes() {
        WikiStore store = newStore();
        List<WikiDraft> drafts = List.of(
                new WikiDraft("D001", "R001", "更新提案", "内容", "observations", "2026-12-21T10:00:00"),
                new WikiDraft("D002", null, "新增提案", "内容2", "observations", "2026-12-21T10:00:00"));

        store.saveDrafts("CUST-A", drafts);
        assertThat(store.loadDrafts("CUST-A")).isEqualTo(drafts);

        store.saveDrafts("CUST-A", List.of());
        assertThat(store.loadDrafts("CUST-A")).isEmpty();
    }
}