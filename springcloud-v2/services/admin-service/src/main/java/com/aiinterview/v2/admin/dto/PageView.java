package com.aiinterview.v2.admin.dto;

import java.util.List;

/**
 * 与 user-service 内部接口一致的分页结构。
 */
public record PageView<T>(List<T> items, long total, int page, int size) {
}
