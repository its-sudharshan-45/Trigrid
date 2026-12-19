package com.trigrid.execution;

import java.util.UUID;

public record ExecutionJob(UUID executionId, int attempt) {}

