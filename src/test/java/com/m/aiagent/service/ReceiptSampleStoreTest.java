package com.m.aiagent.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReceiptSampleStoreTest {

    @TempDir
    Path tempDir;

    private ReceiptSampleStore newStore() {
        ReceiptSampleStore store = new ReceiptSampleStore(tempDir.toString());
        store.loadFromDisk();
        return store;
    }

    @Test
    void addAndListSamples() {
        ReceiptSampleStore store = newStore();

        assertThat(store.addSample("CUST-A", "a.png", new byte[]{1})).isEqualTo(1);
        assertThat(store.addSample("CUST-A", "b.jpg", new byte[]{2})).isEqualTo(2);
        assertThat(store.addSample("CUST-B", "c.webp", new byte[]{3})).isEqualTo(1);

        assertThat(store.listCustomers()).containsExactly(
                java.util.Map.entry("CUST-A", 2), java.util.Map.entry("CUST-B", 1));
        assertThat(store.getSamples("CUST-A")).hasSize(2);
        assertThat(store.getSamples("UNKNOWN")).isEmpty();
    }

    @Test
    void maxThreeSamplesPerCustomer() {
        ReceiptSampleStore store = newStore();
        store.addSample("CUST-A", "1.png", new byte[]{1});
        store.addSample("CUST-A", "2.png", new byte[]{2});
        store.addSample("CUST-A", "3.png", new byte[]{3});

        assertThatThrownBy(() -> store.addSample("CUST-A", "4.png", new byte[]{4}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("上限");
    }

    @Test
    void rejectsInvalidCustomerIdAndFormat() {
        ReceiptSampleStore store = newStore();

        assertThatThrownBy(() -> store.addSample("../etc", "a.png", new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("非法客户ID");
        assertThatThrownBy(() -> store.addSample("CUST-A", "a.gif", new byte[]{1}))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不支持的图片格式");
        assertThatThrownBy(() -> store.addSample("CUST-A", "a.png", new byte[0]))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("图片内容为空");
    }

    @Test
    void reloadsSamplesFromDisk() {
        ReceiptSampleStore store = newStore();
        store.addSample("CUST-A", "a.png", new byte[]{1, 2, 3});

        // 模拟重启：新实例从同一目录重建索引
        ReceiptSampleStore reloaded = newStore();
        assertThat(reloaded.getSamples("CUST-A")).hasSize(1);
        assertThat(reloaded.getSamples("CUST-A").get(0).data()).containsExactly(1, 2, 3);
    }
}