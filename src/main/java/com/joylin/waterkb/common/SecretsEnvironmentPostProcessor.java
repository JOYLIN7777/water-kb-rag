package com.joylin.waterkb.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Docker secrets 加载器：把 /run/secrets 下的文件注入配置源。
 */
public class SecretsEnvironmentPostProcessor implements EnvironmentPostProcessor {

    private static final Logger log = LoggerFactory.getLogger(SecretsEnvironmentPostProcessor.class);

    private static final Path SECRETS_DIR = Paths.get("/run/secrets");

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!Files.isDirectory(SECRETS_DIR)) {
            return;
        }
        Map<String, Object> secrets = new LinkedHashMap<>();
        try (Stream<Path> files = Files.list(SECRETS_DIR)) {
            for (Path file : (Iterable<Path>) files::iterator) {
                if (!Files.isRegularFile(file)) {
                    continue;
                }
                String name = toPropertyName(file.getFileName().toString());
                if (name.isEmpty()) {
                    continue;
                }
                String value = Files.readString(file, StandardCharsets.UTF_8).trim();
                if (!value.isEmpty()) {
                    secrets.put(name, value);
                }
            }
        } catch (Exception e) {
            log.warn("读取 Docker secrets 失败：{}", e.getMessage());
            return;
        }
        if (secrets.isEmpty()) {
            return;
        }
        // 优先级高于环境变量与配置文件：密钥轮换时挂载文件即可生效，无需改镜像
        environment.getPropertySources().addFirst(new MapPropertySource("dockerSecrets", secrets));
        log.info("已从 /run/secrets 加载 {} 个密钥：{}", secrets.size(), secrets.keySet());
    }

    /**
     * 文件名转配置键：db_password 或 db-password 都转成 DB_PASSWORD。
     */
    private static String toPropertyName(String fileName) {
        return fileName.toUpperCase().replace('-', '_').replace('.', '_').trim();
    }
}
