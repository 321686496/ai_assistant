package com.aiinterview.v2.user.dto;

import java.util.List;

public record PageView<T>(List<T> items, long total, int page, int size) {
}
