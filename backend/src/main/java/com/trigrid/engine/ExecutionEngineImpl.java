package com.trigrid.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionHandlerRegistry;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
import com.trigrid.config.AdvancedWorkflowProperties;
import com.trigrid.config.ExecutionProperties;
import com.trigrid.engine.condition.ConditionEvaluationException;
import com.trigrid.engine.condition.ConditionEvaluator;
import com.trigrid.engine.context.ExecutionContext;
import com.trigrid.engine.context.ExecutionContextFactory;
import com.trigrid.engine.expression.ExpressionResolutionException;
import com.trigrid.engine.expression.PathExpressionResolver;
import com.trigrid.engine.graph.ExecutionGraph;
import com.trigrid.engine.graph.GraphEdge;
import com.trigrid.engine.graph.GraphNode;
import com.trigrid.engine.graph.InvalidGraphException;
import com.trigrid.execution.Execution;
import com.trigrid.execution.ExecutionJob;
import com.trigrid.execution.ExecutionJobConsumer;
import com.trigrid.execution.ExecutionLifecycleService;
import com.trigrid.execution.ExecutionLogLevel;
import com.trigrid.execution.ExecutionLogService;
import com.trigrid.execution.ExecutionRepository;
import com.trigrid.execution.ExecutionStep;
import com.trigrid.execution.ExecutionStepRepository;
import com.trigrid.execution.ExecutionStepService;
import com.trigrid.execution.ExecutionTriggerType;
import com.trigrid.execution.FailureKind;
import com.trigrid.execution.StepStatus;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowDefinitionJsonMapper;
import com.trigrid.workflow.WorkflowRepository;
import com.trigrid.workflow.WorkflowStatus;
import com.trigrid.workflow.WorkflowVersion;
import com.trigrid.workflow.WorkflowVersionRepository;
import com.trigrid.workflow.dto.WorkflowDefinition;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Workflow execution engine (06_WORKFLOW_ENGINE.md §7/§8, Phase 6 DAG scheduler).
 *
 * <p>Phase 1–5 ran a sequential BFS over a tree. Phase 6 replaces traversal with a
 * predecessor-aware DAG scheduler: a node runs when every in-scope predecessor is
 * terminal-success (via an active edge) or dead; it is SKIPPED when all in-scope
 * predecessors are dead. This preserves tree semantics exactly (one predecessor)
 * while enabling condition merges at CONTROL_JOIN, parallel branches, loop bodies
 * and sub-workflows. Phase 5 reliability is preserved: steps commit in short
 * transactions, retryable failures persist RETRYING + backoff at step level, and
 * the top-level outcome commits exactly one execution transition
 * (RETRYING/FAILED/CANCELLED/SUCCESS) through {@link ExecutionLifecycleService}.</p>
 */
@Slf4j
@Service
public class ExecutionEngineImpl implements ExecutionEngine, ExecutionJobConsumer {

    public static final String ACTION_NOT_SUPPORTED = "ACTION_NOT_SUPPORTED";
    public static final String INVALID_NODE_CONFIG = "INVALID_NODE_CONFIG";
    public static final String EXECUTION_TIMEOUT = "EXECUTION_TIMEOUT";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    public static final String WORKFLOW_INVALID = "WORKFLOW_INVALID";
    public static final String CONDITION_NODE_TYPE = "CONDITION";
    public static final String PARALLEL_NODE_TYPE = "CONTROL_PARALLEL";
    public static final String JOIN_NODE_TYPE = "CONTROL_JOIN";
    public static final String LOOP_NODE_TYPE = "CONTROL_LOOP";
    public static final String SUB_WORKFLOW_NODE_TYPE = "ACTION_SUB_WORKFLOW";
    public static final String SET_VARIABLE_NODE_TYPE = "ACTION_SET_VARIABLE";

    private enum OutcomeKind { SUCCESS, FAILED_TERMINAL, FAILED_RETRYABLE, CANCELLED, TIMEOUT }

    private record NodeOutcome(
            OutcomeKind kind, String nodeId, String code, String message,
            FailureKind failureKind, Instant nextRetryAt, int maxAttempts) {
        static NodeOutcome success() {
            return new NodeOutcome(OutcomeKind.SUCCESS, null, null, null, null, null, 1);
        }
        static NodeOutcome cancelled() {
            return new NodeOutcome(OutcomeKind.CANCELLED, null, "CANCELLED", "Execution cancelled.", FailureKind.CANCELLED, null, 1);
        }
        static NodeOutcome timeout(String msg) {
            return new NodeOutcome(OutcomeKind.TIMEOUT, null, EXECUTION_TIMEOUT, msg, FailureKind.TIMEOUT, null, 1);
        }
    }

    /** Per-run shared state. Fresh per top-level execution (child runs get their own). */
    private final class RunState {
        final UUID executionId;
        final Execution execution;
        final ExecutionGraph graph;
        final UUID ownerId;
        final Instant deadline;
        final int timeoutSeconds;
        final Map<String, ExecutionStep> stepsByKey = new ConcurrentHashMap<>();

        RunState(UUID executionId, Execution execution, ExecutionGraph graph, UUID ownerId, Instant deadline, int timeoutSeconds) {
            this.executionId = executionId;
            this.execution = execution;
            this.graph = graph;
            this.ownerId = ownerId;
            this.deadline = deadline;
            this.timeoutSeconds = timeoutSeconds;
        }

        String key(String invocationPrefix, String nodeId) {
            return (invocationPrefix == null ? "" : invocationPrefix) + nodeId;
        }
    }

    private final ExecutionRepository executionRepository;
    private final ExecutionLifecycleService lifecycleService;
    private final ExecutionStepService stepService;
    private final ExecutionStepRepository stepRepository;
    private final ExecutionLogService logService;
    private final WorkflowVersionRepository workflowVersionRepository;
    private final WorkflowRepository workflowRepository;
    private final WorkflowDefinitionJsonMapper definitionJsonMapper;
    private final ActionHandlerRegistry handlerRegistry;
    private final PathExpressionResolver expressionResolver;
    private final ConditionEvaluator conditionEvaluator;
    private final ExecutionContextFactory contextFactory;
    private final ExecutionProperties properties;
    private final AdvancedWorkflowProperties advanced;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final RetryManager retryManager;
    private final FailureClassifier failureClassifier;
    private final ExecutorService actionExecutor;
    private final ExecutorService parallelExecutor;

    @Autowired
    public ExecutionEngineImpl(
            ExecutionRepository executionRepository,
            ExecutionLifecycleService lifecycleService,
            ExecutionStepService stepService,
            ExecutionStepRepository stepRepository,
            ExecutionLogService logService,
            WorkflowVersionRepository workflowVersionRepository,
            WorkflowRepository workflowRepository,
            WorkflowDefinitionJsonMapper definitionJsonMapper,
            ActionHandlerRegistry handlerRegistry,
            PathExpressionResolver expressionResolver,
            ConditionEvaluator conditionEvaluator,
            ExecutionContextFactory contextFactory,
            ExecutionProperties properties,
            AdvancedWorkflowProperties advanced,
            ObjectMapper objectMapper,
            Clock clock,
            RetryManager retryManager,
            FailureClassifier failureClassifier) {
        this.executionRepository = executionRepository;
        this.lifecycleService = lifecycleService;
        this.stepService = stepService;
        this.stepRepository = stepRepository;
        this.logService = logService;
        this.workflowVersionRepository = workflowVersionRepository;
        this.workflowRepository = workflowRepository;
        this.definitionJsonMapper = definitionJsonMapper;
        this.handlerRegistry = handlerRegistry;
        this.expressionResolver = expressionResolver;
        this.conditionEvaluator = conditionEvaluator;
        this.contextFactory = contextFactory;
        this.properties = properties;
        this.advanced = advanced == null ? AdvancedWorkflowProperties.defaults() : advanced;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.retryManager = retryManager == null ? new ExponentialBackoffRetryManager() : retryManager;
        this.failureClassifier = failureClassifier == null ? new FailureClassifier() : failureClassifier;
        int threads = Math.max(1, properties.workerThreads());
        java.util.concurrent.atomic.AtomicInteger counter = new java.util.concurrent.atomic.AtomicInteger();
        this.actionExecutor = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "trigrid-action-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        // Separate pool: parallel branch threads block on action futures, so sharing
        // actionExecutor here could starve the pool and deadlock. A cached pool
        // (rather than a fixed one) is required because a branch may itself
        // contain a nested CONTROL_PARALLEL whose branches are submitted to
        // this same executor: with a fixed pool every thread could be a
        // waiting outer branch and the nested branches would never run.
        // Thread growth stays bounded in practice by the branch cap
        // (maxParallelBranches) per parallel node and the worker thread count
        // of concurrently running executions.
        java.util.concurrent.atomic.AtomicInteger pCounter = new java.util.concurrent.atomic.AtomicInteger();
        this.parallelExecutor = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "trigrid-parallel-" + pCounter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /** Back-compat constructor (tests / manual wiring without Phase 6 limits). */
    public ExecutionEngineImpl(
            ExecutionRepository executionRepository,
            ExecutionLifecycleService lifecycleService,
            ExecutionStepService stepService,
            ExecutionStepRepository stepRepository,
            ExecutionLogService logService,
            WorkflowVersionRepository workflowVersionRepository,
            WorkflowDefinitionJsonMapper definitionJsonMapper,
            ActionHandlerRegistry handlerRegistry,
            PathExpressionResolver expressionResolver,
            ConditionEvaluator conditionEvaluator,
            ExecutionContextFactory contextFactory,
            ExecutionProperties properties,
            ObjectMapper objectMapper,
            Clock clock,
            RetryManager retryManager,
            FailureClassifier failureClassifier) {
        this(executionRepository, lifecycleService, stepService, stepRepository, logService,
                workflowVersionRepository, null, definitionJsonMapper, handlerRegistry,
                expressionResolver, conditionEvaluator, contextFactory, properties,
                AdvancedWorkflowProperties.defaults(), objectMapper, clock, retryManager, failureClassifier);
    }

    @PreDestroy
    void shutdownExecutors() {
        actionExecutor.shutdownNow();
        parallelExecutor.shutdownNow();
    }

    @Override
    public void consume(ExecutionJob job) {
        if (job == null || job.executionId() == null) {
            return;
        }
        try {
            run(job.executionId());
        } catch (RuntimeException ex) {
            log.error("Execution job failed executionId={} errorType={}",
                    job.executionId(), ex.getClass().getSimpleName());
        }
    }

    @Override
    public void run(UUID executionId) {
        if (executionId == null) {
            return;
        }
        try {
            runInternal(executionId);
        } catch (RuntimeException ex) {
            handleUnexpectedFailure(executionId, ex);
        }
    }

    private void runInternal(UUID executionId) {
        Execution execution = executionRepository.findById(executionId).orElse(null);
        if (execution == null) {
            log.warn("Execution not found executionId={}", executionId);
            return;
        }
        if (execution.getStatus().isTerminal()) {
            return;
        }
        var claimed = lifecycleService.claimForRun(executionId);
        if (claimed.isEmpty()) {
            log.debug("Execution not claimed executionId={}", executionId);
            return;
        }
        execution = claimed.get();

        WorkflowVersion version = workflowVersionRepository
                .findRuntimeById(execution.getWorkflowVersionId()).orElse(null);
        if (version == null || version.getWorkflow() == null) {
            failExecution(executionId, null, INTERNAL_ERROR,
                    "Workflow version could not be loaded for execution.");
            return;
        }
        UUID ownerId = version.getWorkflow().getOwnerId();

        ExecutionGraph graph;
        try {
            WorkflowDefinition definition = definitionJsonMapper.fromJson(version.getDefinition());
            graph = ExecutionGraph.from(definition);
        } catch (InvalidGraphException | IllegalArgumentException ex) {
            log.error("Workflow graph invalid executionId={} errorType={} message={}",
                    executionId, ex.getClass().getSimpleName(), ex.getMessage());
            failExecution(executionId, null, WORKFLOW_INVALID,
                    "Workflow definition is invalid and cannot be executed.");
            return;
        }

        int timeoutSeconds = resolveTimeoutSeconds(graph);
        Instant started = execution.getStartedAt() == null ? clock.instant() : execution.getStartedAt();
        Instant deadline = started.plusSeconds(timeoutSeconds);

        List<ExecutionStep> existingSteps = stepRepository.findByExecutionIdOrderBySequenceNoAscIdAsc(executionId);
        List<ExecutionStep> successfulSteps = new ArrayList<>();
        RunState run = new RunState(executionId, execution, graph, ownerId, deadline, timeoutSeconds);
        for (ExecutionStep step : existingSteps) {
            String inv = step.getInvocationKey() == null ? "" : step.getInvocationKey();
            run.stepsByKey.put(inv + step.getNodeId(), step);
            if (step.getStatus() == StepStatus.SUCCESS) {
                successfulSteps.add(step);
            }
        }
        ExecutionContext context = contextFactory.create(execution, ownerId, successfulSteps, clock.instant());

        // Seed workflow-level variables (resolved against trigger/nodes), then replay
        // SET_VARIABLE outputs in start-time order so resume continues correctly.
        try {
            for (Map.Entry<String, JsonNode> entry : graph.variables().entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                context.setVariable(entry.getKey(),
                        expressionResolver.resolve(entry.getValue(), context.asMap()));
            }
        } catch (ExpressionResolutionException ex) {
            failExecution(executionId, null, ex.errorCode(), ex.getMessage());
            return;
        }
        successfulSteps.stream()
                .filter(s -> SET_VARIABLE_NODE_TYPE.equals(s.getNodeType()))
                .sorted(Comparator.comparing(s -> s.getStartedAt() == null ? Instant.EPOCH : s.getStartedAt()))
                .forEach(s -> {
                    if (s.getOutput() != null) {
                        context.applyVariables(s.getOutput().get("variables"));
                    }
                });

        List<String> entries = new ArrayList<>();
        for (GraphEdge edge : graph.outgoing(graph.triggerNodeId())) {
            entries.add(edge.target());
        }
        Set<String> topScope = computeScope(graph, entries, Set.of());
        NodeOutcome outcome = executeSubgraph(run, topScope, entries, context, "", null);
        commitOutcome(run, outcome);
    }

    private void commitOutcome(RunState run, NodeOutcome outcome) {
        UUID executionId = run.executionId;
        switch (outcome.kind()) {
            case SUCCESS -> {
                if (isCancellationRequested(executionId)) {
                    lifecycleService.markCancelled(executionId);
                    return;
                }
                if (clock.instant().isAfter(run.deadline)) {
                    failExecution(executionId, null, EXECUTION_TIMEOUT,
                            "Execution exceeded the " + run.timeoutSeconds + " second timeout.", FailureKind.TIMEOUT);
                    return;
                }
                lifecycleService.markSucceeded(executionId);
            }
            case CANCELLED -> lifecycleService.markCancelled(executionId);
            case TIMEOUT -> failExecution(executionId, outcome.nodeId(), EXECUTION_TIMEOUT, outcome.message(), FailureKind.TIMEOUT);
            case FAILED_RETRYABLE -> lifecycleService.markRetrying(executionId, outcome.nodeId(),
                    outcome.code(), outcome.message(),
                    outcome.failureKind() == null ? FailureKind.RETRYABLE : outcome.failureKind(),
                    outcome.nextRetryAt(), Math.max(1, outcome.maxAttempts()));
            case FAILED_TERMINAL -> lifecycleService.markFailed(executionId, outcome.nodeId(),
                    outcome.code(), outcome.message(), outcome.failureKind());
        }
    }

    /**
     * Scope = nodes reachable from entries without crossing a boundary node and
     * without entering loop bodies (loop {@code done} edges only). Loop bodies are
     * executed by the loop processor with their own scope.
     */
    static Set<String> computeScope(ExecutionGraph graph, List<String> entries, Set<String> boundary) {
        Set<String> scope = new LinkedHashSet<>();
        Deque<String> pending = new ArrayDeque<>(entries);
        Set<String> seen = new HashSet<>();
        while (!pending.isEmpty()) {
            String nodeId = pending.removeFirst();
            if (nodeId == null || !seen.add(nodeId) || !graph.hasNode(nodeId)) {
                continue;
            }
            if (boundary.contains(nodeId) || graph.triggerNodeId().equals(nodeId)) {
                continue;
            }
            scope.add(nodeId);
            GraphNode node = graph.node(nodeId);
            for (GraphEdge edge : graph.outgoing(nodeId)) {
                if (LOOP_NODE_TYPE.equals(node.type()) && !"done".equals(edge.sourceHandle())) {
                    continue;
                }
                pending.addLast(edge.target());
            }
        }
        return scope;
    }

    private enum PredState { SATISFIED, DEAD, NOT_READY }

    private NodeOutcome executeSubgraph(
            RunState run, Set<String> scope, List<String> entries,
            ExecutionContext ctx, String invocationPrefix, String branchKey) {
        ExecutionGraph graph = run.graph;
        // Local terminal status per node in this subgraph.
        Map<String, StepStatus> status = new HashMap<>();
        refreshStatuses(run, scope, invocationPrefix, status);

        // Pre-existing FAILED step in scope: fail the subgraph (Phase 1-5 replay rule).
        for (String nodeId : scope) {
            if (status.get(nodeId) == StepStatus.FAILED) {
                ExecutionStep step = run.stepsByKey.get(run.key(invocationPrefix, nodeId));
                String code = step.getErrorCode() == null ? INTERNAL_ERROR : step.getErrorCode();
                if (step.getStatus() == StepStatus.RETRYING) {
                    continue;
                }
                return new NodeOutcome(OutcomeKind.FAILED_TERMINAL, nodeId, code,
                        step.getErrorMessage(), failureClassifier.classifyCode(code), null,
                        Math.max(1, step.getMaxAttempts()));
            }
        }

        Set<String> entrySet = new HashSet<>(entries);
        while (true) {
            refreshStatuses(run, scope, invocationPrefix, status);
            if (scope.stream().allMatch(id -> {
                StepStatus s = status.get(id);
                return s == StepStatus.SUCCESS || s == StepStatus.SKIPPED || s == StepStatus.FAILED;
            })) {
                return NodeOutcome.success();
            }
            if (isCancellationRequested(run.executionId)) {
                return NodeOutcome.cancelled();
            }
            if (branchKey == null) {
                // Only the main (non-branch) thread renews: concurrent renewals race @Version.
                lifecycleService.renewLease(run.executionId);
            }
            if (clock.instant().isAfter(run.deadline)) {
                return NodeOutcome.timeout("Execution exceeded the " + run.timeoutSeconds + " second timeout.");
            }

            String next = null;
            boolean nextAllDead = false;
            for (GraphNode candidate : graph.nodes()) {
                String nodeId = candidate.id();
                if (!scope.contains(nodeId)) {
                    continue;
                }
                StepStatus s = status.get(nodeId);
                if (s == StepStatus.SUCCESS || s == StepStatus.SKIPPED || s == StepStatus.FAILED) {
                    continue;
                }
                boolean hasInScopePred = false;
                boolean allDead = true;
                boolean ready = true;
                for (GraphEdge in : graph.incoming(nodeId)) {
                    String pred = in.target();
                    if (!scope.contains(pred)) {
                        continue;
                    }
                    hasInScopePred = true;
                    PredState ps = predState(run, pred, in.sourceHandle(), invocationPrefix, status);
                    if (ps == PredState.NOT_READY) {
                        ready = false;
                        break;
                    }
                    if (ps == PredState.SATISFIED) {
                        allDead = false;
                    }
                }
                if (!ready) {
                    continue;
                }
                next = nodeId;
                nextAllDead = hasInScopePred && allDead;
                break;
            }
            if (next == null) {
                // No ready node but unfinished work remains: invalid graph or a
                // predecessor outside this subgraph was never satisfied.
                log.error("Graph scheduling deadlock executionId={} scope={} statuses={}",
                        run.executionId, scope, status);
                return new NodeOutcome(OutcomeKind.FAILED_TERMINAL, null, WORKFLOW_INVALID,
                        "Workflow graph could not be scheduled.", FailureKind.NON_RETRYABLE, null, 1);
            }

            GraphNode node = graph.node(next);
            if (nextAllDead) {
                ExecutionStep skipped = stepService.skipStep(run.executionId, node.id(), node.type(),
                        node.label(), node.order() + 1, null, invocationPrefix, branchKey);
                run.stepsByKey.put(run.key(invocationPrefix, next), skipped);
                status.put(next, StepStatus.SKIPPED);
                continue;
            }

            ExecutionStep existing = run.stepsByKey.get(run.key(invocationPrefix, next));
            if (existing != null && existing.getStatus() == StepStatus.SUCCESS) {
                // Replay: restore effects into this context, don't re-run.
                ctx.recordNodeOutput(next, existing.getOutput());
                if (SET_VARIABLE_NODE_TYPE.equals(node.type()) && existing.getOutput() != null) {
                    ctx.applyVariables(existing.getOutput().get("variables"));
                }
                status.put(next, StepStatus.SUCCESS);
                continue;
            }

            ctx.setNow(clock.instant());
            NodeOutcome outcome = processNode(run, node, ctx, invocationPrefix, branchKey);
            if (outcome.kind() != OutcomeKind.SUCCESS) {
                return outcome;
            }
            status.put(next, StepStatus.SUCCESS);
        }
    }

    private void refreshStatuses(RunState run, Set<String> scope, String invocationPrefix, Map<String, StepStatus> status) {
        // completeStep commits in its own transaction on a different entity instance,
        // so the cached step objects go stale (status/output). Re-read from the DB.
        for (String nodeId : scope) {
            stepRepository.findByExecutionIdAndNodeIdAndInvocationKey(
                    run.executionId, nodeId, invocationPrefix == null ? "" : invocationPrefix)
                    .ifPresent(step -> run.stepsByKey.put(
                            run.key(invocationPrefix, nodeId), step));
        }
        for (String nodeId : scope) {
            ExecutionStep step = run.stepsByKey.get(run.key(invocationPrefix, nodeId));
            if (step != null && (step.getStatus() == StepStatus.SUCCESS
                    || step.getStatus() == StepStatus.SKIPPED || step.getStatus() == StepStatus.FAILED)) {
                status.put(nodeId, step.getStatus());
            } else {
                status.putIfAbsent(nodeId, StepStatus.PENDING);
            }
        }
    }

    private PredState predState(RunState run, String predId, String sourceHandle,
                                String invocationPrefix, Map<String, StepStatus> status) {
        StepStatus s = status.get(predId);
        if (s == StepStatus.SKIPPED) {
            return PredState.DEAD;
        }
        if (s != StepStatus.SUCCESS) {
            return PredState.NOT_READY;
        }
        GraphNode pred = run.graph.node(predId);
        if (CONDITION_NODE_TYPE.equals(pred.type())) {
            ExecutionStep step = run.stepsByKey.get(run.key(invocationPrefix, predId));
            String branch = step == null ? null : branchOf(step.getOutput());
            if (branch == null) {
                return PredState.NOT_READY;
            }
            return branch.equals(sourceHandle) ? PredState.SATISFIED : PredState.DEAD;
        }
        return PredState.SATISFIED;
    }

    private NodeOutcome processNode(RunState run, GraphNode node, ExecutionContext ctx,
                                    String invocationPrefix, String branchKey) {
        return switch (node.type()) {
            case CONDITION_NODE_TYPE -> processConditionNode(run, node, ctx, invocationPrefix, branchKey);
            case LOOP_NODE_TYPE -> processLoopNode(run, node, ctx, invocationPrefix, branchKey);
            case PARALLEL_NODE_TYPE -> processParallelNode(run, node, ctx, invocationPrefix, branchKey);
            case JOIN_NODE_TYPE -> processJoinNode(run, node, ctx, invocationPrefix, branchKey);
            case SUB_WORKFLOW_NODE_TYPE -> processSubWorkflowNode(run, node, ctx, invocationPrefix, branchKey);
            default -> processActionNode(run, node, ctx, invocationPrefix, branchKey);
        };
    }

    // ---------- CONDITION ----------

    private NodeOutcome processConditionNode(RunState run, GraphNode node, ExecutionContext ctx,
                                             String inv, String branchKey) {
        JsonNode rawConfig = node.config();
        JsonNode resolvedConfig;
        try {
            resolvedConfig = expressionResolver.resolve(rawConfig, ctx.asMap());
        } catch (ExpressionResolutionException ex) {
            ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                    node.order() + 1, rawConfig, 1, run.executionId + ":" + node.id(), inv, branchKey);
            run.stepsByKey.put(run.key(inv, node.id()), step);
            return failStepOutcome(run, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        }
        ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                node.order() + 1, resolvedConfig, 1, run.executionId + ":" + node.id(), inv, branchKey);
        run.stepsByKey.put(run.key(inv, node.id()), step);
        if (step.getStatus() == StepStatus.SUCCESS) {
            ctx.recordNodeOutput(node.id(), step.getOutput());
            return NodeOutcome.success();
        }
        boolean result;
        try {
            result = conditionEvaluator.evaluate(rawConfig, ctx.asMap());
        } catch (ExpressionResolutionException | ConditionEvaluationException ex) {
            String msg = ex instanceof ConditionEvaluationException ce ? ce.getMessage() : ((ExpressionResolutionException) ex).getMessage();
            String code = ex instanceof ConditionEvaluationException ce ? ce.errorCode() : ((ExpressionResolutionException) ex).errorCode();
            return failStepOutcome(run, step, node.id(), code, msg, FailureKind.NON_RETRYABLE, null);
        } catch (RuntimeException ex) {
            log.warn("Condition evaluation failed executionId={} nodeId={} errorType={}",
                    run.executionId, node.id(), ex.getClass().getSimpleName());
            return failStepOutcome(run, step, node.id(), INTERNAL_ERROR, "Condition evaluation failed unexpectedly.", FailureKind.NON_RETRYABLE, null);
        }
        String branch = result ? "true" : "false";
        ObjectNode output = objectMapper.createObjectNode();
        output.put("result", result);
        output.put("branch", branch);
        try {
            stepService.completeStep(step.getId(), output);
        } catch (RuntimeException ex) {
            return failStepOutcome(run, step, node.id(), INTERNAL_ERROR, "Step result could not be saved.", FailureKind.NON_RETRYABLE, null);
        }
        ctx.recordNodeOutput(node.id(), output);
        logService.log(run.executionId, step.getId(), ExecutionLogLevel.INFO,
                "Node '" + displayName(node) + "' evaluated to " + branch + ".", nodeMetadata(node.id()));
        return NodeOutcome.success();
    }

    // ---------- ACTION (incl. SET_VARIABLE / TRANSFORM handlers) ----------

    private NodeOutcome processActionNode(RunState run, GraphNode node, ExecutionContext ctx,
                                          String inv, String branchKey) {
        RetryPolicy policy = resolveRetryPolicy(run.graph, node);
        JsonNode rawConfig = node.config();
        JsonNode resolvedConfig;
        try {
            resolvedConfig = expressionResolver.resolve(rawConfig, ctx.asMap());
        } catch (ExpressionResolutionException ex) {
            ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                    node.order() + 1, rawConfig, policy.maxAttempts(), run.executionId + ":" + node.id(), inv, branchKey);
            run.stepsByKey.put(run.key(inv, node.id()), step);
            return failStepOutcome(run, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        }
        ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                node.order() + 1, resolvedConfig, policy.maxAttempts(),
                run.executionId + ":" + node.id(), inv, branchKey);
        run.stepsByKey.put(run.key(inv, node.id()), step);
        if (step.getStatus() == StepStatus.SUCCESS) {
            ctx.recordNodeOutput(node.id(), step.getOutput());
            if (SET_VARIABLE_NODE_TYPE.equals(node.type()) && step.getOutput() != null) {
                ctx.applyVariables(step.getOutput().get("variables"));
            }
            return NodeOutcome.success();
        }
        ActionHandler handler = handlerRegistry.find(node.type()).orElse(null);
        if (handler == null) {
            return failStepOutcome(run, step, node.id(), ACTION_NOT_SUPPORTED,
                    "Action type '" + node.type() + "' is not supported.", FailureKind.NON_RETRYABLE, null);
        }
        try {
            handler.validate(resolvedConfig);
        } catch (InvalidNodeConfigException ex) {
            return failStepOutcome(run, step, node.id(), INVALID_NODE_CONFIG, ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        }
        ActionResult result;
        try {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("stepId", step.getId());
            metadata.put("nodeType", node.type());
            metadata.put("attempt", step.getAttempt());
            ActionContext actionContext = new ActionContext(resolvedConfig, run.executionId, node.id(),
                    step.getOperationKey(), run.ownerId, metadata);
            result = executeWithTimeout(handler, actionContext);
        } catch (RetryableActionException ex) {
            return failStepOutcome(run, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.RETRYABLE, policy);
        } catch (NonRetryableActionException ex) {
            return failStepOutcome(run, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        } catch (InvalidNodeConfigException ex) {
            return failStepOutcome(run, step, node.id(), INVALID_NODE_CONFIG, ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        } catch (ActionTimeoutException ex) {
            return failStepOutcome(run, step, node.id(), "ACTION_TIMEOUT", ex.getMessage(), FailureKind.TIMEOUT, policy);
        } catch (RuntimeException ex) {
            log.error("Unexpected action failure executionId={} nodeId={} nodeType={} errorType={}",
                    run.executionId, node.id(), node.type(), ex.getClass().getSimpleName());
            return failStepOutcome(run, step, node.id(), INTERNAL_ERROR, "Action failed unexpectedly.", FailureKind.NON_RETRYABLE, null);
        }
        if (result != null && result.waiting()) {
            return failStepOutcome(run, step, node.id(), ACTION_NOT_SUPPORTED,
                    "Waiting actions are not supported by this execution runtime.", FailureKind.NON_RETRYABLE, null);
        }
        JsonNode output;
        try {
            Map<String, Object> outputMap = result == null || result.output() == null ? Map.of() : result.output();
            output = objectMapper.valueToTree(outputMap);
        } catch (RuntimeException ex) {
            return failStepOutcome(run, step, node.id(), INTERNAL_ERROR, "Action output could not be serialized.", FailureKind.NON_RETRYABLE, null);
        }
        try {
            stepService.completeStep(step.getId(), output);
        } catch (RuntimeException ex) {
            return failStepOutcome(run, step, node.id(), INTERNAL_ERROR, "Step result could not be saved.", FailureKind.NON_RETRYABLE, null);
        }
        ctx.recordNodeOutput(node.id(), output);
        if (SET_VARIABLE_NODE_TYPE.equals(node.type())) {
            ctx.applyVariables(output.get("variables"));
        }
        logService.log(run.executionId, step.getId(), ExecutionLogLevel.INFO,
                "Node '" + displayName(node) + "' completed successfully.", nodeMetadata(node.id()));
        return NodeOutcome.success();
    }

    // ---------- CONTROL_JOIN ----------

    private NodeOutcome processJoinNode(RunState run, GraphNode node, ExecutionContext ctx,
                                        String inv, String branchKey) {
        ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                node.order() + 1, node.config(), 1, run.executionId + ":" + node.id(), inv, branchKey);
        run.stepsByKey.put(run.key(inv, node.id()), step);
        if (step.getStatus() == StepStatus.SUCCESS) {
            ctx.recordNodeOutput(node.id(), step.getOutput());
            return NodeOutcome.success();
        }
        ObjectNode inputs = objectMapper.createObjectNode();
        for (GraphEdge in : run.graph.incoming(node.id())) {
            inputs.set(in.target(), ctx.nodeOutput(in.target()));
        }
        ObjectNode output = objectMapper.createObjectNode();
        output.set("inputs", inputs);
        try {
            stepService.completeStep(step.getId(), output);
        } catch (RuntimeException ex) {
            return failStepOutcome(run, step, node.id(), INTERNAL_ERROR, "Step result could not be saved.", FailureKind.NON_RETRYABLE, null);
        }
        ctx.recordNodeOutput(node.id(), output);
        logService.log(run.executionId, step.getId(), ExecutionLogLevel.INFO,
                "Join node '" + displayName(node) + "' synchronized branches.", nodeMetadata(node.id()));
        return NodeOutcome.success();
    }

    // ---------- CONTROL_PARALLEL ----------

    private NodeOutcome processParallelNode(RunState run, GraphNode node, ExecutionContext ctx,
                                            String inv, String branchKey) {
        RetryPolicy policy = resolveRetryPolicy(run.graph, node);
        JsonNode rawConfig = node.config();
        JsonNode resolvedConfig;
        try {
            resolvedConfig = expressionResolver.resolve(rawConfig, ctx.asMap());
        } catch (ExpressionResolutionException ex) {
            ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                    node.order() + 1, rawConfig, policy.maxAttempts(), run.executionId + ":" + node.id(), inv, branchKey);
            run.stepsByKey.put(run.key(inv, node.id()), step);
            return failStepOutcome(run, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        }
        ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                node.order() + 1, resolvedConfig, policy.maxAttempts(),
                run.executionId + ":" + node.id(), inv, branchKey);
        run.stepsByKey.put(run.key(inv, node.id()), step);
        if (step.getStatus() == StepStatus.SUCCESS) {
            ctx.recordNodeOutput(node.id(), step.getOutput());
            return NodeOutcome.success();
        }

        List<GraphEdge> branchEdges = run.graph.outgoing(node.id());
        if (branchEdges.size() > advanced.maxParallelBranches()) {
            return failStepOutcome(run, step, node.id(), "PARALLEL_LIMIT_EXCEEDED",
                    "Parallel node has " + branchEdges.size() + " branches; limit is " + advanced.maxParallelBranches() + ".",
                    FailureKind.NON_RETRYABLE, null);
        }
        String failurePolicy = resolvedConfig == null ? "COLLECT" : resolvedConfig.path("failurePolicy").asText("COLLECT");
        if (!"FAIL_FAST".equals(failurePolicy)) {
            failurePolicy = "COLLECT";
        }
        String joinId = findJoinFor(run.graph, node.id(), branchEdges);

        record BranchTask(int index, String entry, String key, ExecutionContext ctx, Set<String> scope) {}
        List<BranchTask> tasks = new ArrayList<>();
        for (int i = 0; i < branchEdges.size(); i++) {
            String entry = branchEdges.get(i).target();
            String bKey = node.id() + ":branch-" + i;
            Set<String> scope = joinId == null
                    ? computeScope(run.graph, List.of(entry), Set.of())
                    : computeScope(run.graph, List.of(entry), Set.of(joinId));
            tasks.add(new BranchTask(i, entry, bKey, ctx.fork(), scope));
        }

        Map<Integer, Future<NodeOutcome>> futures = new LinkedHashMap<>();
        for (BranchTask task : tasks) {
            futures.put(task.index(), parallelExecutor.submit(
                    () -> executeSubgraph(run, task.scope(), List.of(task.entry()), task.ctx(), inv, task.key())));
        }

        Map<Integer, NodeOutcome> outcomes = new HashMap<>();
        boolean failFast = "FAIL_FAST".equals(failurePolicy);
        boolean stop = false;
        int waitSlices = 0;
        while (!stop && outcomes.size() < tasks.size()) {
            boolean progressed = false;
            for (BranchTask task : tasks) {
                if (outcomes.containsKey(task.index())) {
                    continue;
                }
                Future<NodeOutcome> future = futures.get(task.index());
                if (!future.isDone()) {
                    continue;
                }
                progressed = true;
                NodeOutcome outcome;
                try {
                    outcome = future.get();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    outcome = new NodeOutcome(OutcomeKind.CANCELLED, task.entry(), "CANCELLED",
                            "Parallel branch interrupted.", FailureKind.CANCELLED, null, 1);
                } catch (ExecutionException ex) {
                    log.error("Parallel branch failed unexpectedly executionId={} branch={} errorType={}",
                            run.executionId, task.key(), ex.getCause() == null ? "?" : ex.getCause().getClass().getSimpleName());
                    outcome = new NodeOutcome(OutcomeKind.FAILED_TERMINAL, task.entry(), INTERNAL_ERROR,
                            "Parallel branch failed unexpectedly.", FailureKind.UNKNOWN, null, 1);
                }
                outcomes.put(task.index(), outcome);
                if (failFast && outcome.kind() != OutcomeKind.SUCCESS) {
                    futures.values().forEach(f -> f.cancel(true));
                    stop = true;
                }
            }
            if (outcomes.size() >= tasks.size()) {
                break;
            }
            if (!progressed) {
                // Block briefly on a pending branch instead of sleep-polling
                // every 2 ms (which also issued a cancellation DB query per
                // iteration). Cancellation/deadline are re-checked at most
                // every ~300 ms of waiting.
                BranchTask pendingTask = null;
                for (BranchTask task : tasks) {
                    if (!outcomes.containsKey(task.index())) {
                        pendingTask = task;
                        break;
                    }
                }
                if (pendingTask == null) {
                    break;
                }
                try {
                    NodeOutcome outcome = futures.get(pendingTask.index()).get(100, TimeUnit.MILLISECONDS);
                    outcomes.put(pendingTask.index(), outcome);
                    if (failFast && outcome.kind() != OutcomeKind.SUCCESS) {
                        futures.values().forEach(f -> f.cancel(true));
                        stop = true;
                    }
                } catch (java.util.concurrent.TimeoutException ex) {
                    waitSlices++;
                    if (waitSlices % 3 == 0
                            && (clock.instant().isAfter(run.deadline)
                                    || isCancellationRequested(run.executionId))) {
                        futures.values().forEach(f -> f.cancel(true));
                        outcomes.put(-1, NodeOutcome.cancelled());
                        break;
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    futures.values().forEach(f -> f.cancel(true));
                    break;
                } catch (ExecutionException ex) {
                    log.error("Parallel branch failed unexpectedly executionId={} branch={} errorType={}",
                            run.executionId, pendingTask.key(),
                            ex.getCause() == null ? "?" : ex.getCause().getClass().getSimpleName());
                    outcomes.put(pendingTask.index(), new NodeOutcome(OutcomeKind.FAILED_TERMINAL,
                            pendingTask.entry(), INTERNAL_ERROR,
                            "Parallel branch failed unexpectedly.", FailureKind.UNKNOWN, null, 1));
                    if (failFast) {
                        futures.values().forEach(f -> f.cancel(true));
                        stop = true;
                    }
                }
            }
        }
        // Collect any cancelled futures' outcomes without blocking indefinitely.
        for (BranchTask task : tasks) {
            outcomes.computeIfAbsent(task.index(), idx -> {
                try {
                    return futures.get(idx).get(1, TimeUnit.SECONDS);
                } catch (Exception ex) {
                    return new NodeOutcome(OutcomeKind.CANCELLED, task.entry(), "CANCELLED",
                            "Parallel branch cancelled.", FailureKind.CANCELLED, null, 1);
                }
            });
            ctx.mergeFrom(task.ctx());
        }

        NodeOutcome representative = null;
        for (BranchTask task : tasks) {
            NodeOutcome o = outcomes.get(task.index());
            if (o != null && o.kind() != OutcomeKind.SUCCESS) {
                representative = o;
                break;
            }
        }
        if (representative == null) {
            ArrayNode branches = objectMapper.createArrayNode();
            for (BranchTask task : tasks) {
                ObjectNode b = objectMapper.createObjectNode();
                b.put("branchKey", task.key());
                b.put("entryNodeId", task.entry());
                b.put("status", "SUCCESS");
                branches.add(b);
            }
            ObjectNode output = objectMapper.createObjectNode();
            output.put("failurePolicy", failurePolicy);
            output.set("branches", branches);
            if (joinId != null) {
                output.put("joinNodeId", joinId);
            }
            try {
                stepService.completeStep(step.getId(), output);
            } catch (RuntimeException ex) {
                return failStepOutcome(run, step, node.id(), INTERNAL_ERROR, "Step result could not be saved.", FailureKind.NON_RETRYABLE, null);
            }
            ctx.recordNodeOutput(node.id(), output);
            logService.log(run.executionId, step.getId(), ExecutionLogLevel.INFO,
                    "Parallel node '" + displayName(node) + "' completed " + tasks.size() + " branches.", nodeMetadata(node.id()));
            return NodeOutcome.success();
        }
        if (representative.kind() == OutcomeKind.CANCELLED) {
            return representative;
        }
        // Mirror the representative failure onto the parallel step itself.
        if (representative.kind() == OutcomeKind.FAILED_RETRYABLE) {
            failStepOutcome(run, step, node.id(), representative.code(), representative.message(),
                    representative.failureKind(), policy);
        } else {
            failStepOutcome(run, step, node.id(), representative.code(), representative.message(),
                    FailureKind.NON_RETRYABLE, null);
        }
        return representative;
    }

    private String findJoinFor(ExecutionGraph graph, String parallelId, List<GraphEdge> branchEdges) {
        // Nearest CONTROL_JOIN reachable from every branch entry (or the entry itself).
        Set<String> candidates = new LinkedHashSet<>();
        Deque<String> pending = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        pending.addLast(parallelId);
        while (!pending.isEmpty()) {
            String cur = pending.removeFirst();
            if (!seen.add(cur)) {
                continue;
            }
            if (JOIN_NODE_TYPE.equals(graph.node(cur).type()) && !parallelId.equals(cur)) {
                candidates.add(cur);
                continue;
            }
            for (GraphEdge e : graph.outgoing(cur)) {
                pending.addLast(e.target());
            }
        }
        for (String candidate : candidates) {
            boolean allReach = true;
            for (GraphEdge branch : branchEdges) {
                String entry = branch.target();
                if (!entry.equals(candidate)
                        && !computeReachable(graph, entry).contains(candidate)) {
                    allReach = false;
                    break;
                }
            }
            if (allReach) {
                return candidate;
            }
        }
        return candidates.isEmpty() ? null : candidates.iterator().next();
    }

    private Set<String> computeReachable(ExecutionGraph graph, String from) {
        Set<String> reached = new HashSet<>();
        Deque<String> pending = new ArrayDeque<>();
        pending.addLast(from);
        while (!pending.isEmpty()) {
            String cur = pending.removeFirst();
            if (!reached.add(cur)) {
                continue;
            }
            for (GraphEdge e : graph.outgoing(cur)) {
                pending.addLast(e.target());
            }
        }
        return reached;
    }

    // ---------- CONTROL_LOOP ----------

    private NodeOutcome processLoopNode(RunState run, GraphNode node, ExecutionContext ctx,
                                        String inv, String branchKey) {
        RetryPolicy policy = resolveRetryPolicy(run.graph, node);
        JsonNode rawConfig = node.config();
        JsonNode resolvedConfig;
        try {
            resolvedConfig = expressionResolver.resolve(rawConfig, ctx.asMap());
        } catch (ExpressionResolutionException ex) {
            ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                    node.order() + 1, rawConfig, policy.maxAttempts(), run.executionId + ":" + node.id(), inv, branchKey);
            run.stepsByKey.put(run.key(inv, node.id()), step);
            return failStepOutcome(run, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        }
        ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                node.order() + 1, resolvedConfig, policy.maxAttempts(),
                run.executionId + ":" + node.id(), inv, branchKey);
        run.stepsByKey.put(run.key(inv, node.id()), step);
        if (step.getStatus() == StepStatus.SUCCESS) {
            ctx.recordNodeOutput(node.id(), step.getOutput());
            return NodeOutcome.success();
        }

        JsonNode source = resolvedConfig == null ? null : resolvedConfig.get("source");
        if (source == null || !source.isArray()) {
            return failStepOutcome(run, step, node.id(), "INVALID_LOOP_SOURCE",
                    "Loop 'source' must resolve to an array.", FailureKind.NON_RETRYABLE, null);
        }
        int configuredMax = advanced.maxLoopIterations();
        JsonNode maxNode = resolvedConfig.get("maxIterations");
        if (maxNode != null && maxNode.isNumber()) {
            configuredMax = Math.min(configuredMax, maxNode.intValue());
        }
        int effectiveMax = Math.max(0, Math.min(configuredMax, advanced.maxLoopIterations()));
        if (source.size() > effectiveMax) {
            return failStepOutcome(run, step, node.id(), "LOOP_LIMIT_EXCEEDED",
                    "Loop source has " + source.size() + " items; limit is " + effectiveMax + ".",
                    FailureKind.NON_RETRYABLE, null);
        }

        List<String> bodyEntries = new ArrayList<>();
        for (GraphEdge e : run.graph.outgoing(node.id())) {
            if ("body".equals(e.sourceHandle())) {
                bodyEntries.add(e.target());
            }
        }
        Set<String> bodyScope = computeScope(run.graph, bodyEntries, Set.of(node.id()));

        ArrayNode results = objectMapper.createArrayNode();
        for (int i = 0; i < source.size(); i++) {
            if (isCancellationRequested(run.executionId)) {
                return NodeOutcome.cancelled();
            }
            if (branchKey == null) {
                lifecycleService.renewLease(run.executionId);
            }
            if (clock.instant().isAfter(run.deadline)) {
                return NodeOutcome.timeout("Execution exceeded the " + run.timeoutSeconds + " second timeout.");
            }
            String iterPrefix = inv + node.id() + "[" + i + "]/";
            ExecutionContext childCtx = ctx.fork();
            childCtx.setLoop(source.get(i), i);
            NodeOutcome bodyOutcome = executeSubgraph(run, bodyScope, bodyEntries, childCtx, iterPrefix, branchKey);
            ctx.mergeFrom(childCtx);
            if (bodyOutcome.kind() != OutcomeKind.SUCCESS) {
                if (bodyOutcome.kind() == OutcomeKind.FAILED_RETRYABLE) {
                    failStepOutcome(run, step, node.id(), bodyOutcome.code(), bodyOutcome.message(),
                            bodyOutcome.failureKind(), policy);
                } else if (bodyOutcome.kind() == OutcomeKind.FAILED_TERMINAL || bodyOutcome.kind() == OutcomeKind.TIMEOUT) {
                    failStepOutcome(run, step, node.id(), bodyOutcome.code(), bodyOutcome.message(),
                            FailureKind.NON_RETRYABLE, null);
                }
                return bodyOutcome;
            }
            ObjectNode iteration = objectMapper.createObjectNode();
            iteration.put("index", i);
            ObjectNode outputs = objectMapper.createObjectNode();
            for (String bodyNodeId : bodyScope) {
                outputs.set(bodyNodeId, childCtx.nodeOutput(bodyNodeId));
            }
            iteration.set("outputs", outputs);
            results.add(iteration);
        }

        ObjectNode output = objectMapper.createObjectNode();
        output.put("count", source.size());
        output.set("results", results);
        try {
            stepService.completeStep(step.getId(), output);
        } catch (RuntimeException ex) {
            return failStepOutcome(run, step, node.id(), INTERNAL_ERROR, "Step result could not be saved.", FailureKind.NON_RETRYABLE, null);
        }
        ctx.clearLoop();
        ctx.recordNodeOutput(node.id(), output);
        logService.log(run.executionId, step.getId(), ExecutionLogLevel.INFO,
                "Loop node '" + displayName(node) + "' completed " + source.size() + " iterations.", nodeMetadata(node.id()));
        return NodeOutcome.success();
    }

    // ---------- ACTION_SUB_WORKFLOW ----------

    private NodeOutcome processSubWorkflowNode(RunState run, GraphNode node, ExecutionContext ctx,
                                               String inv, String branchKey) {
        RetryPolicy policy = resolveRetryPolicy(run.graph, node);
        JsonNode rawConfig = node.config();
        JsonNode resolvedConfig;
        try {
            resolvedConfig = expressionResolver.resolve(rawConfig, ctx.asMap());
        } catch (ExpressionResolutionException ex) {
            ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                    node.order() + 1, rawConfig, policy.maxAttempts(), run.executionId + ":" + node.id(), inv, branchKey);
            run.stepsByKey.put(run.key(inv, node.id()), step);
            return failStepOutcome(run, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        }
        ExecutionStep step = stepService.startStep(run.executionId, node.id(), node.type(), node.label(),
                node.order() + 1, resolvedConfig, policy.maxAttempts(),
                run.executionId + ":" + node.id(), inv, branchKey);
        run.stepsByKey.put(run.key(inv, node.id()), step);
        if (step.getStatus() == StepStatus.SUCCESS) {
            ctx.recordNodeOutput(node.id(), step.getOutput());
            return NodeOutcome.success();
        }
        if (workflowRepository == null) {
            return failStepOutcome(run, step, node.id(), "SUB_WORKFLOW_NOT_FOUND",
                    "Sub-workflow lookup is unavailable.", FailureKind.NON_RETRYABLE, null);
        }
        String workflowIdText = resolvedConfig == null ? null : resolvedConfig.path("workflowId").asText(null);
        UUID childWorkflowId;
        try {
            childWorkflowId = workflowIdText == null ? null : UUID.fromString(workflowIdText);
        } catch (IllegalArgumentException ex) {
            childWorkflowId = null;
        }
        if (childWorkflowId == null) {
            return failStepOutcome(run, step, node.id(), "SUB_WORKFLOW_NOT_FOUND",
                    "Sub-workflow 'workflowId' is missing or invalid.", FailureKind.NON_RETRYABLE, null);
        }
        Workflow childWorkflow = workflowRepository.findRuntimeById(childWorkflowId).orElse(null);
        if (childWorkflow == null || !run.ownerId.equals(childWorkflow.getOwnerId())) {
            return failStepOutcome(run, step, node.id(), "SUB_WORKFLOW_NOT_FOUND",
                    "Sub-workflow was not found for this owner.", FailureKind.NON_RETRYABLE, null);
        }
        if (childWorkflow.getStatus() != WorkflowStatus.ACTIVE || childWorkflow.getActiveVersion() == null) {
            return failStepOutcome(run, step, node.id(), "SUB_WORKFLOW_NOT_ACTIVE",
                    "Sub-workflow must be ACTIVE to be invoked.", FailureKind.NON_RETRYABLE, null);
        }
        int childDepth = run.execution.getDepth() + 1;
        if (childDepth > advanced.maxSubWorkflowDepth()) {
            return failStepOutcome(run, step, node.id(), "SUB_WORKFLOW_DEPTH_EXCEEDED",
                    "Sub-workflow depth " + childDepth + " exceeds limit " + advanced.maxSubWorkflowDepth() + ".",
                    FailureKind.NON_RETRYABLE, null);
        }
        JsonNode input = resolvedConfig.get("input");
        JsonNode payload = input != null && input.isObject() ? input.deepCopy() : JsonNodeFactory.instance.objectNode();
        String idemKey = "sub:" + run.executionId + ":" + node.id() + ":" + inv;
        var creation = lifecycleService.create(childWorkflowId, childWorkflow.getActiveVersion().getId(),
                ExecutionTriggerType.SUB_WORKFLOW, payload, idemKey, run.executionId, node.id(), childDepth);

        Execution child = executionRepository.findById(creation.executionId()).orElse(null);
        if (child == null) {
            return failStepOutcome(run, step, node.id(), "SUB_WORKFLOW_NOT_FOUND",
                    "Child execution could not be loaded.", FailureKind.NON_RETRYABLE, null);
        }
        if (!child.getStatus().isTerminal()) {
            run(child.getId());
            child = executionRepository.findById(child.getId()).orElse(child);
        }
        switch (child.getStatus()) {
            case SUCCESS -> {
                ObjectNode outputs = objectMapper.createObjectNode();
                for (ExecutionStep childStep : stepRepository.findByExecutionIdOrderBySequenceNoAscIdAsc(child.getId())) {
                    if (childStep.getStatus() == StepStatus.SUCCESS && childStep.getOutput() != null) {
                        outputs.set(childStep.getNodeId(), childStep.getOutput());
                    }
                }
                ObjectNode output = objectMapper.createObjectNode();
                output.put("childExecutionId", child.getId().toString());
                output.put("status", "SUCCESS");
                output.set("outputs", outputs);
                try {
                    stepService.completeStep(step.getId(), output);
                } catch (RuntimeException ex) {
                    return failStepOutcome(run, step, node.id(), INTERNAL_ERROR, "Step result could not be saved.", FailureKind.NON_RETRYABLE, null);
                }
                ctx.recordNodeOutput(node.id(), output);
                logService.log(run.executionId, step.getId(), ExecutionLogLevel.INFO,
                        "Sub-workflow node '" + displayName(node) + "' completed (child " + child.getId() + ").", nodeMetadata(node.id()));
                return NodeOutcome.success();
            }
            case FAILED -> {
                String code = child.getErrorCode() == null || child.getErrorCode().isBlank()
                        ? "SUB_WORKFLOW_FAILED" : child.getErrorCode();
                return failStepOutcome(run, step, node.id(), code,
                        child.getErrorMessage() == null ? "Sub-workflow failed." : child.getErrorMessage(),
                        FailureKind.NON_RETRYABLE, null);
            }
            case CANCELLED -> {
                return failStepOutcome(run, step, node.id(), "SUB_WORKFLOW_CANCELLED",
                        "Sub-workflow execution was cancelled.", FailureKind.NON_RETRYABLE, null);
            }
            default -> {
                // Child still RETRYING/RUNNING (its own backoff will pace it); Phase 5
                // parent retry re-checks the same child execution idempotently.
                return failStepOutcome(run, step, node.id(), "SUB_WORKFLOW_PENDING",
                        "Sub-workflow is " + child.getStatus() + "; retrying parent.",
                        FailureKind.RETRYABLE, policy);
            }
        }
    }

    // ---------- failure / retry plumbing ----------

    private NodeOutcome failStepOutcome(RunState run, ExecutionStep step, String nodeId, String code,
                                        String message, FailureKind kind, RetryPolicy policy) {
        String safeCode = code == null || code.isBlank() ? INTERNAL_ERROR : code;
        String safeMessage = message == null || message.isBlank() ? safeCode : message;
        FailureKind effectiveKind = kind == null ? failureClassifier.classifyCode(safeCode) : kind;
        String nodeName = step.getNodeName() == null || step.getNodeName().isBlank() ? nodeId : step.getNodeName();
        int attempt = step.getAttempt();
        int maxAttempts = Math.max(1, step.getMaxAttempts());
        if (policy != null && failureClassifier.isRetryable(effectiveKind, attempt, maxAttempts)) {
            java.time.Duration delay = retryManager.delayFor(attempt, policy);
            Instant nextRetry = clock.instant().plus(delay);
            stepService.retryStep(step.getId(), safeCode, safeMessage, effectiveKind, nextRetry);
            logService.log(run.executionId, step.getId(), ExecutionLogLevel.WARN,
                    "Node '" + nodeName + "' failed (attempt " + attempt + "/" + maxAttempts
                            + "), retry scheduled at " + nextRetry + ": " + safeCode,
                    nodeMetadata(nodeId));
            return new NodeOutcome(OutcomeKind.FAILED_RETRYABLE, nodeId, safeCode, safeMessage,
                    effectiveKind, nextRetry, maxAttempts);
        }
        stepService.failStep(step.getId(), safeCode, safeMessage, effectiveKind);
        logService.log(run.executionId, step.getId(), ExecutionLogLevel.ERROR,
                "Node '" + nodeName + "' failed: " + safeCode + " - " + safeMessage, nodeMetadata(nodeId));
        return new NodeOutcome(OutcomeKind.FAILED_TERMINAL, nodeId, safeCode, safeMessage, effectiveKind, null, maxAttempts);
    }

    private void failExecution(UUID executionId, String nodeId, String code, String message) {
        lifecycleService.markFailed(executionId, nodeId, code, message, failureClassifier.classifyCode(code));
    }

    private void failExecution(UUID executionId, String nodeId, String code, String message, FailureKind kind) {
        lifecycleService.markFailed(executionId, nodeId, code, message, kind);
    }

    private RetryPolicy resolveRetryPolicy(ExecutionGraph graph, GraphNode node) {
        RetryPolicy base = new RetryPolicy(
                properties.defaultMaxRetries(),
                properties.retryInitialDelayMs(),
                properties.retryMultiplier(),
                properties.retryMaxDelayMs(),
                properties.retryJitter());
        var wf = graph.retryPolicy();
        if (wf != null) {
            base = base.overlay(wf.maxRetries(), wf.initialDelayMs(), wf.multiplier(), wf.maxDelayMs(), wf.jitter());
        }
        var nodeRetry = node.retry();
        if (nodeRetry != null) {
            base = base.overlay(nodeRetry.maxRetries(), nodeRetry.initialDelayMs(), nodeRetry.multiplier(),
                    nodeRetry.maxDelayMs(), nodeRetry.jitter());
        }
        return base;
    }

    private boolean isCancellationRequested(UUID executionId) {
        return executionRepository.findById(executionId)
                .map(e -> e.getCancelRequestedAt() != null)
                .orElse(false);
    }

    private ActionResult executeWithTimeout(ActionHandler handler, ActionContext actionContext) {
        int timeoutSeconds = properties.actionTimeoutSeconds();
        Future<ActionResult> future = actionExecutor.submit(() -> handler.execute(actionContext));
        try {
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            throw new ActionTimeoutException(
                    "Action timed out after " + timeoutSeconds + " seconds. "
                            + "Note: an already-submitted external request may not be cancellable.");
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while executing action", ex);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof RuntimeException re) throw re;
            if (cause instanceof Error err) throw err;
            throw new IllegalStateException("Action failed", cause);
        }
    }

    static final class ActionTimeoutException extends RuntimeException {
        ActionTimeoutException(String message) { super(message); }
    }

    private void handleUnexpectedFailure(UUID executionId, RuntimeException error) {
        log.error("Unexpected execution engine failure executionId={} errorType={}",
                executionId, error == null ? "null" : error.getClass().getSimpleName());
        try {
            Execution current = executionRepository.findById(executionId).orElse(null);
            if (current != null && !current.getStatus().isTerminal()) {
                lifecycleService.markFailed(executionId, null, INTERNAL_ERROR, "Unexpected internal error.");
            }
        } catch (RuntimeException nested) {
            log.error("Unable to mark execution failed executionId={} errorType={}",
                    executionId, nested.getClass().getSimpleName());
        }
    }

    private int resolveTimeoutSeconds(ExecutionGraph graph) {
        Integer workflowTimeout = graph.timeoutSeconds();
        int requested = workflowTimeout != null && workflowTimeout > 0
                ? workflowTimeout
                : properties.defaultTimeoutSeconds();
        return Math.max(1, Math.min(requested, properties.maxTimeoutSeconds()));
    }

    private static String branchOf(JsonNode output) {
        if (output == null || !output.isObject()) {
            return null;
        }
        JsonNode branch = output.get("branch");
        if (branch != null && branch.isTextual()) {
            if ("true".equals(branch.asText()) || "false".equals(branch.asText())) {
                return branch.asText();
            }
        }
        JsonNode result = output.get("result");
        if (result != null && result.isBoolean()) {
            return result.booleanValue() ? "true" : "false";
        }
        return null;
    }

    private static String displayName(GraphNode node) {
        return node.label() == null || node.label().isBlank() ? node.id() : node.label();
    }

    private ObjectNode nodeMetadata(String nodeId) {
        ObjectNode metadata = objectMapper.createObjectNode();
        metadata.put("nodeId", nodeId);
        return metadata;
    }
}
