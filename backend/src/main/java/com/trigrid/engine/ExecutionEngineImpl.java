package com.trigrid.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.action.ActionContext;
import com.trigrid.action.ActionHandler;
import com.trigrid.action.ActionHandlerRegistry;
import com.trigrid.action.ActionResult;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.action.RetryableActionException;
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
import com.trigrid.execution.FailureKind;
import com.trigrid.execution.ExecutionLogService;
import com.trigrid.execution.ExecutionRepository;
import com.trigrid.execution.ExecutionStep;
import com.trigrid.execution.ExecutionStepRepository;
import com.trigrid.execution.ExecutionStepService;
import com.trigrid.execution.ExecutionTriggerType;
import com.trigrid.execution.StepStatus;
import com.trigrid.workflow.WorkflowDefinitionJsonMapper;
import com.trigrid.workflow.WorkflowVersion;
import com.trigrid.workflow.WorkflowVersionRepository;
import com.trigrid.workflow.dto.WorkflowDefinition;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Sequential workflow execution engine per 06_WORKFLOW_ENGINE.md §7 and §8.
 *
 * <p>Jobs are processed one node at a time in declaration order. Every node
 * transition commits in its own short transaction before and after external
 * action I/O. Conditions choose a branch and mark unchosen subtrees
 * {@code SKIPPED}. Phase 5 reliability: executions are claimed under a lease,
 * retryable step failures move the execution to RETRYING with exponential
 * backoff persisted as a durable task, non-retryable/exhausted failures are
 * terminal (dead-letter state FAILED with history preserved).</p>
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

    private final ExecutionRepository executionRepository;
    private final ExecutionLifecycleService lifecycleService;
    private final ExecutionStepService stepService;
    private final ExecutionStepRepository stepRepository;
    private final ExecutionLogService logService;
    private final WorkflowVersionRepository workflowVersionRepository;
    private final WorkflowDefinitionJsonMapper definitionJsonMapper;
    private final ActionHandlerRegistry handlerRegistry;
    private final PathExpressionResolver expressionResolver;
    private final ConditionEvaluator conditionEvaluator;
    private final ExecutionContextFactory contextFactory;
    private final ExecutionProperties properties;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final RetryManager retryManager;
    private final FailureClassifier failureClassifier;
    private final ExecutorService actionExecutor;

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
        this.executionRepository = Objects.requireNonNull(executionRepository, "executionRepository");
        this.lifecycleService = Objects.requireNonNull(lifecycleService, "lifecycleService");
        this.stepService = Objects.requireNonNull(stepService, "stepService");
        this.stepRepository = Objects.requireNonNull(stepRepository, "stepRepository");
        this.logService = Objects.requireNonNull(logService, "logService");
        this.workflowVersionRepository =
                Objects.requireNonNull(workflowVersionRepository, "workflowVersionRepository");
        this.definitionJsonMapper = Objects.requireNonNull(definitionJsonMapper, "definitionJsonMapper");
        this.handlerRegistry = Objects.requireNonNull(handlerRegistry, "handlerRegistry");
        this.expressionResolver = Objects.requireNonNull(expressionResolver, "expressionResolver");
        this.conditionEvaluator = Objects.requireNonNull(conditionEvaluator, "conditionEvaluator");
        this.contextFactory = Objects.requireNonNull(contextFactory, "contextFactory");
        this.properties = Objects.requireNonNull(properties, "properties");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.retryManager = retryManager == null ? new ExponentialBackoffRetryManager() : retryManager;
        this.failureClassifier = failureClassifier == null ? new FailureClassifier() : failureClassifier;
        int threads = Math.max(1, properties.workerThreads());
        java.util.concurrent.atomic.AtomicInteger counter = new java.util.concurrent.atomic.AtomicInteger();
        this.actionExecutor = Executors.newFixedThreadPool(threads, r -> {
            Thread t = new Thread(r, "trigrid-action-" + counter.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void shutdownActionExecutor() {
        actionExecutor.shutdownNow();
    }

    @Override
    public void consume(ExecutionJob job) {
        if (job == null || job.executionId() == null) {
            return;
        }
        try {
            run(job.executionId());
        } catch (RuntimeException ex) {
            log.error(
                    "Execution job failed executionId={} errorType={}",
                    job.executionId(),
                    ex.getClass().getSimpleName());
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
        // Atomic lease claim: prevents concurrent duplicate execution of the same row.
        var claimed = lifecycleService.claimForRun(executionId);
        if (claimed.isEmpty()) {
            log.debug("Execution not claimed (not due, cancelled, or owned by another worker) executionId={}", executionId);
            return;
        }
        execution = claimed.get();

        WorkflowVersion version = workflowVersionRepository
                .findRuntimeById(execution.getWorkflowVersionId())
                .orElse(null);
        if (version == null || version.getWorkflow() == null) {
            failExecution(
                    executionId,
                    null,
                    INTERNAL_ERROR,
                    "Workflow version could not be loaded for execution.");
            return;
        }
        UUID ownerId = version.getWorkflow().getOwnerId();

        ExecutionGraph graph;
        try {
            WorkflowDefinition definition = definitionJsonMapper.fromJson(version.getDefinition());
            graph = ExecutionGraph.from(definition);
        } catch (InvalidGraphException | IllegalArgumentException ex) {
            failExecution(
                    executionId,
                    null,
                    WORKFLOW_INVALID,
                    "Workflow definition is invalid and cannot be executed.");
            return;
        }

        int timeoutSeconds = resolveTimeoutSeconds(graph);
        Instant started = execution.getStartedAt() == null ? clock.instant() : execution.getStartedAt();
        Instant deadline = started.plusSeconds(timeoutSeconds);
        Instant now = clock.instant();

        List<ExecutionStep> existingSteps = stepRepository.findByExecutionIdOrderBySequenceNoAscIdAsc(executionId);
        Map<String, ExecutionStep> stepsByNode = new LinkedHashMap<>();
        List<ExecutionStep> successfulSteps = new ArrayList<>();
        for (ExecutionStep step : existingSteps) {
            stepsByNode.put(step.getNodeId(), step);
            if (step.getStatus() == StepStatus.SUCCESS) {
                successfulSteps.add(step);
            }
        }
        ExecutionContext context = contextFactory.create(execution, ownerId, successfulSteps, now);

        Deque<String> queue = new ArrayDeque<>();
        for (GraphEdge edge : graph.outgoing(graph.triggerNodeId())) {
            queue.addLast(edge.target());
        }
        Set<String> visited = new HashSet<>();

        while (!queue.isEmpty()) {
            if (isCancellationRequested(executionId)) {
                lifecycleService.markCancelled(executionId);
                log.info("execution cancelled executionId={}", executionId);
                return;
            }
            lifecycleService.renewLease(executionId);
            if (isPastDeadline(deadline)) {
                failExecution(
                        executionId,
                        null,
                        EXECUTION_TIMEOUT,
                        "Execution exceeded the " + timeoutSeconds + " second timeout.",
                        FailureKind.TIMEOUT);
                return;
            }
            String nodeId = queue.removeFirst();
            if (!visited.add(nodeId) || !graph.hasNode(nodeId)) {
                continue;
            }
            GraphNode node = graph.node(nodeId);
            ExecutionStep existing = stepsByNode.get(nodeId);

            if (existing != null && existing.getStatus() == StepStatus.SKIPPED) {
                skipSubtree(executionId, graph, nodeId, stepsByNode);
                continue;
            }
            if (existing != null && existing.getStatus() == StepStatus.FAILED) {
                failExecution(
                        executionId,
                        nodeId,
                        existing.getErrorCode() == null ? INTERNAL_ERROR : existing.getErrorCode(),
                        existing.getErrorMessage());
                return;
            }
            if (existing != null && existing.getStatus() == StepStatus.SUCCESS) {
                if (CONDITION_NODE_TYPE.equals(node.type())) {
                    String branch = branchOf(existing.getOutput());
                    if (branch == null) {
                        failExecution(
                                executionId,
                                nodeId,
                                INTERNAL_ERROR,
                                "Stored condition output is invalid.");
                        return;
                    }
                    applyConditionBranch(executionId, graph, nodeId, branch, queue, stepsByNode);
                } else {
                    enqueueAll(graph, nodeId, queue);
                }
                continue;
            }

            context.setNow(clock.instant());
            if (CONDITION_NODE_TYPE.equals(node.type())) {
                if (!processConditionNode(
                        execution, graph, node, context, queue, stepsByNode, ownerId)) {
                    return;
                }
            } else {
                if (!processActionNode(execution, graph, node, context, queue, stepsByNode, ownerId)) {
                    return;
                }
            }
        }

        if (isCancellationRequested(executionId)) {
            lifecycleService.markCancelled(executionId);
            return;
        }
        if (isPastDeadline(deadline)) {
            failExecution(
                    executionId,
                    null,
                    EXECUTION_TIMEOUT,
                    "Execution exceeded the " + timeoutSeconds + " second timeout.",
                    FailureKind.TIMEOUT);
            return;
        }
        lifecycleService.markSucceeded(executionId);
    }

    private boolean processConditionNode(
            Execution execution,
            ExecutionGraph graph,
            GraphNode node,
            ExecutionContext context,
            Deque<String> queue,
            Map<String, ExecutionStep> stepsByNode,
            UUID ownerId) {
        JsonNode rawConfig = node.config();
        JsonNode resolvedConfig;
        try {
            resolvedConfig = expressionResolver.resolve(rawConfig, context.asMap());
        } catch (ExpressionResolutionException ex) {
            ExecutionStep step = stepService.startStep(
                    execution.getId(),
                    node.id(),
                    node.type(),
                    node.label(),
                    node.order() + 1,
                    rawConfig);
            stepsByNode.put(node.id(), step);
            return failNode(execution, step, node.id(), ex.errorCode(), ex.getMessage());
        }

        ExecutionStep step = stepService.startStep(
                execution.getId(),
                node.id(),
                node.type(),
                node.label(),
                node.order() + 1,
                resolvedConfig);
        stepsByNode.put(node.id(), step);
        if (step.getStatus() == StepStatus.SUCCESS) {
            String branch = branchOf(step.getOutput());
            if (branch == null) {
                return failNode(execution, step, node.id(), INTERNAL_ERROR, "Stored condition output is invalid.");
            }
            applyConditionBranch(execution.getId(), graph, node.id(), branch, queue, stepsByNode);
            return true;
        }

        boolean result;
        try {
            result = conditionEvaluator.evaluate(rawConfig, context.asMap());
        } catch (ExpressionResolutionException ex) {
            return failNode(execution, step, node.id(), ex.errorCode(), ex.getMessage());
        } catch (ConditionEvaluationException ex) {
            return failNode(execution, step, node.id(), ex.errorCode(), ex.getMessage());
        } catch (RuntimeException ex) {
            log.warn(
                    "Condition evaluation failed executionId={} nodeId={} errorType={}",
                    execution.getId(),
                    node.id(),
                    ex.getClass().getSimpleName());
            return failNode(execution, step, node.id(), INTERNAL_ERROR, "Condition evaluation failed unexpectedly.");
        }

        String branch = result ? "true" : "false";
        ObjectNode output = objectMapper.createObjectNode();
        output.put("result", result);
        output.put("branch", branch);
        try {
            stepService.completeStep(step.getId(), output);
        } catch (RuntimeException ex) {
            log.error(
                    "Unable to complete condition step executionId={} nodeId={} errorType={}",
                    execution.getId(),
                    node.id(),
                    ex.getClass().getSimpleName());
            return failNode(execution, step, node.id(), INTERNAL_ERROR, "Step result could not be saved.");
        }
        context.recordNodeOutput(node.id(), output);
        logService.log(
                execution.getId(),
                step.getId(),
                ExecutionLogLevel.INFO,
                "Node '" + displayName(node) + "' evaluated to " + branch + ".",
                nodeMetadata(node.id()));
        applyConditionBranch(execution.getId(), graph, node.id(), branch, queue, stepsByNode);
        return true;
    }

    private boolean processActionNode(
            Execution execution,
            ExecutionGraph graph,
            GraphNode node,
            ExecutionContext context,
            Deque<String> queue,
            Map<String, ExecutionStep> stepsByNode,
            UUID ownerId) {
        RetryPolicy policy = resolveRetryPolicy(graph, node);
        JsonNode rawConfig = node.config();
        JsonNode resolvedConfig;
        try {
            resolvedConfig = expressionResolver.resolve(rawConfig, context.asMap());
        } catch (ExpressionResolutionException ex) {
            ExecutionStep step = stepService.startStep(
                    execution.getId(),
                    node.id(),
                    node.type(),
                    node.label(),
                    node.order() + 1,
                    rawConfig);
            stepsByNode.put(node.id(), step);
            return failNode(execution, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        }

        ExecutionStep step = stepService.startStep(
                execution.getId(),
                node.id(),
                node.type(),
                node.label(),
                node.order() + 1,
                resolvedConfig,
                policy.maxAttempts(),
                execution.getId() + ":" + node.id());
        stepsByNode.put(node.id(), step);
        if (step.getStatus() == StepStatus.SUCCESS) {
            enqueueAll(graph, node.id(), queue);
            return true;
        }

        ActionHandler handler = handlerRegistry.find(node.type()).orElse(null);
        if (handler == null) {
            return failNode(
                    execution,
                    step,
                    node.id(),
                    ACTION_NOT_SUPPORTED,
                    "Action type '" + node.type() + "' is not supported.",
                    FailureKind.NON_RETRYABLE,
                    null);
        }

        try {
            handler.validate(resolvedConfig);
        } catch (InvalidNodeConfigException ex) {
            return failNode(execution, step, node.id(), INVALID_NODE_CONFIG, ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        }

        ActionResult result;
        try {
            Map<String, Object> metadata = new LinkedHashMap<>();
            metadata.put("stepId", step.getId());
            metadata.put("nodeType", node.type());
            metadata.put("attempt", step.getAttempt());
            ActionContext actionContext = new ActionContext(
                    resolvedConfig,
                    execution.getId(),
                    node.id(),
                    execution.getId() + ":" + node.id(),
                    ownerId,
                    metadata);
            result = executeWithTimeout(handler, actionContext);
        } catch (RetryableActionException ex) {
            return failNode(execution, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.RETRYABLE, policy);
        } catch (NonRetryableActionException ex) {
            return failNode(execution, step, node.id(), ex.errorCode(), ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        } catch (InvalidNodeConfigException ex) {
            return failNode(execution, step, node.id(), INVALID_NODE_CONFIG, ex.getMessage(), FailureKind.NON_RETRYABLE, null);
        } catch (ActionTimeoutException ex) {
            return failNode(execution, step, node.id(), "ACTION_TIMEOUT", ex.getMessage(), FailureKind.TIMEOUT, policy);
        } catch (RuntimeException ex) {
            log.error(
                    "Unexpected action failure executionId={} nodeId={} nodeType={} errorType={}",
                    execution.getId(),
                    node.id(),
                    node.type(),
                    ex.getClass().getSimpleName());
            return failNode(execution, step, node.id(), INTERNAL_ERROR, "Action failed unexpectedly.");
        }

        if (result != null && result.waiting()) {
            return failNode(
                    execution,
                    step,
                    node.id(),
                    ACTION_NOT_SUPPORTED,
                    "Waiting actions are not supported by this execution runtime.");
        }

        JsonNode output;
        try {
            Map<String, Object> outputMap =
                    result == null || result.output() == null ? Map.of() : result.output();
            output = objectMapper.valueToTree(outputMap);
        } catch (RuntimeException ex) {
            log.error(
                    "Unable to serialize action output executionId={} nodeId={} errorType={}",
                    execution.getId(),
                    node.id(),
                    ex.getClass().getSimpleName());
            return failNode(execution, step, node.id(), INTERNAL_ERROR, "Action output could not be serialized.");
        }

        try {
            stepService.completeStep(step.getId(), output);
        } catch (RuntimeException ex) {
            log.error(
                    "Unable to complete action step executionId={} nodeId={} errorType={}",
                    execution.getId(),
                    node.id(),
                    ex.getClass().getSimpleName());
            return failNode(execution, step, node.id(), INTERNAL_ERROR, "Step result could not be saved.");
        }
        context.recordNodeOutput(node.id(), output);
        logService.log(
                execution.getId(),
                step.getId(),
                ExecutionLogLevel.INFO,
                "Node '" + displayName(node) + "' completed successfully.",
                nodeMetadata(node.id()));
        enqueueAll(graph, node.id(), queue);
        return true;
    }

    private void applyConditionBranch(
            UUID executionId,
            ExecutionGraph graph,
            String nodeId,
            String branch,
            Deque<String> queue,
            Map<String, ExecutionStep> stepsByNode) {
        for (GraphEdge edge : graph.outgoingForBranch(nodeId, branch)) {
            queue.addLast(edge.target());
        }
        for (GraphEdge edge : graph.outgoing(nodeId)) {
            if (!branch.equals(edge.sourceHandle())) {
                skipSubtree(executionId, graph, edge.target(), stepsByNode);
            }
        }
    }

    private void enqueueAll(ExecutionGraph graph, String nodeId, Deque<String> queue) {
        for (GraphEdge edge : graph.outgoing(nodeId)) {
            queue.addLast(edge.target());
        }
    }

    private void skipSubtree(
            UUID executionId,
            ExecutionGraph graph,
            String startNodeId,
            Map<String, ExecutionStep> stepsByNode) {
        if (!graph.hasNode(startNodeId)) {
            return;
        }
        Deque<String> pending = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        pending.push(startNodeId);
        while (!pending.isEmpty()) {
            String nodeId = pending.pop();
            if (!seen.add(nodeId) || !graph.hasNode(nodeId)) {
                continue;
            }
            GraphNode node = graph.node(nodeId);
            ExecutionStep existing = stepsByNode.get(nodeId);
            if (existing == null || !existing.getStatus().isTerminal()) {
                ExecutionStep skipped = stepService.skipStep(
                        executionId,
                        node.id(),
                        node.type(),
                        node.label(),
                        node.order() + 1,
                        null);
                stepsByNode.put(nodeId, skipped);
            }
            for (GraphEdge edge : graph.outgoing(nodeId)) {
                pending.push(edge.target());
            }
        }
    }

    private boolean failNode(
            Execution execution,
            ExecutionStep step,
            String nodeId,
            String errorCode,
            String errorMessage) {
        return failNode(execution, step, nodeId, errorCode, errorMessage,
                failureClassifier.classifyCode(errorCode), null);
    }

    private boolean failNode(
            Execution execution,
            ExecutionStep step,
            String nodeId,
            String errorCode,
            String errorMessage,
            FailureKind kind,
            RetryPolicy policy) {
        String code = errorCode == null || errorCode.isBlank() ? INTERNAL_ERROR : errorCode;
        String message = errorMessage == null || errorMessage.isBlank() ? code : errorMessage;
        FailureKind effectiveKind = kind == null ? failureClassifier.classifyCode(code) : kind;
        String nodeName = step.getNodeName() == null || step.getNodeName().isBlank()
                ? nodeId
                : step.getNodeName();
        int attempt = step.getAttempt();
        int maxAttempts = Math.max(1, step.getMaxAttempts());
        if (policy != null && failureClassifier.isRetryable(effectiveKind, attempt, maxAttempts)) {
            java.time.Duration delay = retryManager.delayFor(attempt, policy);
            Instant nextRetry = clock.instant().plus(delay);
            stepService.retryStep(step.getId(), code, message, effectiveKind, nextRetry);
            logService.log(
                    execution.getId(),
                    step.getId(),
                    ExecutionLogLevel.WARN,
                    "Node '" + nodeName + "' failed (attempt " + attempt + "/" + maxAttempts
                            + "), retry scheduled at " + nextRetry + ": " + code,
                    nodeMetadata(nodeId));
            log.info("execution retry scheduled executionId={} nodeId={} attempt={} nextRetryAt={} errorCode={}",
                    execution.getId(), nodeId, attempt, nextRetry, code);
            lifecycleService.markRetrying(execution.getId(), nodeId, code, message, effectiveKind, nextRetry, maxAttempts);
            return false;
        }
        stepService.failStep(step.getId(), code, message, effectiveKind);
        logService.log(
                execution.getId(),
                step.getId(),
                ExecutionLogLevel.ERROR,
                "Node '" + nodeName + "' failed: " + code + " - " + message,
                nodeMetadata(nodeId));
        lifecycleService.markFailed(execution.getId(), nodeId, code, message, effectiveKind);
        return false;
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
        log.error(
                "Unexpected execution engine failure executionId={} errorType={}",
                executionId,
                error == null ? "null" : error.getClass().getSimpleName());
        try {
            Execution current = executionRepository.findById(executionId).orElse(null);
            if (current != null && !current.getStatus().isTerminal()) {
                lifecycleService.markFailed(executionId, null, INTERNAL_ERROR, "Unexpected internal error.");
            }
        } catch (RuntimeException nested) {
            log.error(
                    "Unable to mark execution failed executionId={} errorType={}",
                    executionId,
                    nested.getClass().getSimpleName());
        }
    }

    private int resolveTimeoutSeconds(ExecutionGraph graph) {
        Integer workflowTimeout = graph.timeoutSeconds();
        int requested = workflowTimeout != null && workflowTimeout > 0
                ? workflowTimeout
                : properties.defaultTimeoutSeconds();
        return Math.max(1, Math.min(requested, properties.maxTimeoutSeconds()));
    }

    private boolean isPastDeadline(Instant deadline) {
        return clock.instant().isAfter(deadline);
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
