package com.aiinterview.v2.admin.service;

import com.aiinterview.v2.admin.entity.SystemConfig;
import com.aiinterview.v2.admin.repository.SystemConfigRepository;
import com.aiinterview.v2.common.error.BusinessException;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * system_config 的读取与在线更新。
 */
@Service
public class SystemConfigService {

    private final SystemConfigRepository repository;

    public SystemConfigService(SystemConfigRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public Map<String, String> all() {
        Map<String, String> configs = new LinkedHashMap<>();
        repository.findAll(Sort.by(Sort.Direction.ASC, "configKey"))
                .forEach(config -> configs.put(config.getConfigKey(), config.getConfigValue()));
        return configs;
    }

    @Transactional
    public void upsert(String key, String value) {
        if (key == null || key.isBlank() || key.length() > 64) {
            throw BusinessException.badRequest("INVALID_CONFIG_KEY", "配置键不合法");
        }
        repository.findById(key)
                .ifPresentOrElse(existing -> existing.update(value),
                        () -> repository.save(new SystemConfig(key, value)));
    }
}
