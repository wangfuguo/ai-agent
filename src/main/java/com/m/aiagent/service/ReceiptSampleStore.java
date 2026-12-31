package com.m.aiagent.service;

import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 客户回单样例存储：磁盘持久化（data/receipt-samples/{customerId}/）+ 内存索引。
 * 每个客户最多 3 张样例，支持 png/jpg/jpeg/webp。
 */
@Component
public class ReceiptSampleStore {

    /** 一张回单样例：存储文件名 + 图片字节 */
    public record Sample(String fileName, byte[] data) {
    }

    static final int MAX_SAMPLES_PER_CUSTOMER = 3;
    private static final Pattern CUSTOMER_ID_PATTERN = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final List<String> SUPPORTED_EXTENSIONS = List.of("png", "jpg", "jpeg", "webp");

    private final Path root;
    private final Map<String, List<Sample>> samplesByCustomer = new ConcurrentHashMap<>();

    public ReceiptSampleStore(@Value("${receipt.samples.dir:data/receipt-samples}") String dir) {
        this.root = Path.of(dir);
    }

    @PostConstruct
    void loadFromDisk() {
        if (!Files.isDirectory(root)) {
            return;
        }
        try (Stream<Path> customerDirs = Files.list(root)) {
            customerDirs.filter(Files::isDirectory)
                    .filter(dir -> CUSTOMER_ID_PATTERN.matcher(dir.getFileName().toString()).matches())
                    .forEach(this::loadCustomerDir);
        } catch (IOException e) {
            throw new UncheckedIOException("加载回单样例目录失败: " + root, e);
        }
    }

    private void loadCustomerDir(Path customerDir) {
        String customerId = customerDir.getFileName().toString();
        try (Stream<Path> files = Files.list(customerDir)) {
            List<Sample> samples = files.filter(Files::isRegularFile)
                    .filter(file -> SUPPORTED_EXTENSIONS.contains(extensionOf(file.getFileName().toString())))
                    .sorted(Comparator.comparing(Path::getFileName))
                    .map(file -> new Sample(file.getFileName().toString(), readBytes(file)))
                    .toList();
            if (!samples.isEmpty()) {
                samplesByCustomer.put(customerId, new ArrayList<>(samples));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("加载客户回单样例失败: " + customerId, e);
        }
    }

    /**
     * 新增一张样例，返回该客户当前样例数。
     */
    public synchronized int addSample(String customerId, String fileName, byte[] data) {
        validateCustomerId(customerId);
        String extension = extensionOf(fileName);
        if (!SUPPORTED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException("不支持的图片格式: " + fileName + "，仅支持 png/jpg/jpeg/webp");
        }
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("图片内容为空");
        }
        List<Sample> samples = samplesByCustomer.computeIfAbsent(customerId, key -> new ArrayList<>());
        if (samples.size() >= MAX_SAMPLES_PER_CUSTOMER) {
            throw new IllegalArgumentException("客户 " + customerId + " 的样例已达上限 " + MAX_SAMPLES_PER_CUSTOMER + " 张");
        }
        String storedName = System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 8) + "." + extension;
        try {
            Path customerDir = root.resolve(customerId);
            Files.createDirectories(customerDir);
            Files.write(customerDir.resolve(storedName), data);
        } catch (IOException e) {
            throw new UncheckedIOException("保存回单样例失败: " + customerId, e);
        }
        samples.add(new Sample(storedName, data));
        return samples.size();
    }

    public List<Sample> getSamples(String customerId) {
        return List.copyOf(samplesByCustomer.getOrDefault(customerId, List.of()));
    }

    /** 客户ID -> 样例数，按客户ID排序 */
    public Map<String, Integer> listCustomers() {
        Map<String, Integer> result = new LinkedHashMap<>();
        samplesByCustomer.keySet().stream().sorted()
                .forEach(customerId -> result.put(customerId, samplesByCustomer.get(customerId).size()));
        return result;
    }

    public static MimeType mimeTypeOf(String fileName) {
        return switch (extensionOf(fileName)) {
            case "png" -> MimeTypeUtils.IMAGE_PNG;
            case "webp" -> MimeTypeUtils.parseMimeType("image/webp");
            default -> MimeTypeUtils.IMAGE_JPEG;
        };
    }

    private static void validateCustomerId(String customerId) {
        if (customerId == null || !CUSTOMER_ID_PATTERN.matcher(customerId).matches()) {
            throw new IllegalArgumentException("非法客户ID: " + customerId + "，仅允许字母/数字/下划线/中划线，长度1~64");
        }
    }

    private static String extensionOf(String fileName) {
        if (fileName == null) {
            return "";
        }
        int dot = fileName.lastIndexOf('.');
        return dot < 0 ? "" : fileName.substring(dot + 1).toLowerCase();
    }

    private static byte[] readBytes(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException("读取回单样例失败: " + file, e);
        }
    }
}