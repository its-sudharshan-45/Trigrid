package com.trigrid.engine;

/**
 * Periodic sweeper that recovers stuck PENDING, RETRYING, WAITING, or expired-lease RUNNING executions.
 */
public interface RecoverySweeper {

    void sweep();
}

