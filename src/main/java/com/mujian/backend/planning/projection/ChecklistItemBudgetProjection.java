package com.mujian.backend.planning.projection;

/** 按成员的历史快照计算冻结预算，并核对快照归属。 */
public record ChecklistItemBudgetProjection(
    String checklistId, String skuId, String factoryId, int quantity, String skuSnapshotJson) {}
