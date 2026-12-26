package com.trigrid.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Phase 6 runtime limits for loops, parallel branches, and sub-workflows.
 *
 * <p>Kept separate from {@link ExecutionProperties} so its positional constructor
 * (used by existing tests) stays stable. Values are bounded so configuration
 * cannot disable execution limits.</p>
 */
@ConfigurationProperties(prefix = "trigrid.execution.advanced")
public record AdvancedWorkflowProperties(
        Integer maxLoopIterations,
        Integer maxSubWorkflowDepth,
        Integer maxParallelBranches,
        Integer parallelWorkerThreads) {

    public static final int DEFAULT_MAX_LOOP_ITERATIONS = 100;
    public static final int MAX_LOOP_ITERATIONS_HARD_CAP = 1000;
    public static final int DEFAULT_MAX_SUB_WORKFLOW_DEPTH = 3;
    public static final int DEFAULT_MAX_PARALLEL_BRANCHES = 8;
    public static final int DEFAULT_PARALLEL_WORKER_THREADS = 4;

    public AdvancedWorkflowProperties {
        maxLoopIterations = bounded(maxLoopIterations, DEFAULT_MAX_LOOP_ITERATIONS, 1, MAX_LOOP_ITERATIONS_HARD_CAP);
        maxSubWorkflowDepth = bounded(maxSubWorkflowDepth, DEFAULT_MAX_SUB_WORKFLOW_DEPTH, 0, 10);
        maxParallelBranches = bounded(maxParallelBranches, DEFAULT_MAX_PARALLEL_BRANCHES, 1, 32);
        parallelWorkerThreads = bounded(parallelWorkerThreads, DEFAULT_PARALLEL_WORKER_THREADS, 1, 32);
    }

    public static AdvancedWorkflowProperties defaults() {
        return new AdvancedWorkflowProperties(null, null, null, null);
    }

    private static int bounded(Integer value, int fallback, int min, int max) {
        int resolved = value == null ? fallback : value;
        return Math.max(min, Math.min(max, resolved));
    }
}
