package com.aiinterview.v2.ai.assistant.repository;

import com.aiinterview.v2.ai.assistant.entity.AgentToolSetting;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentToolSettingRepository extends JpaRepository<AgentToolSetting, String> {
}
