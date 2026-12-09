package com.aiinterview.v2.ai.repository;

import com.aiinterview.v2.ai.entity.AiSetting;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AiSettingRepository extends JpaRepository<AiSetting, String> {
}
