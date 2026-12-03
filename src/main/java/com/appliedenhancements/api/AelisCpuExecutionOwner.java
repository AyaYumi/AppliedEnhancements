package com.appliedenhancements.api;

/**
 * A CPU or its execution logic can declare responsibility for its own task and
 * material ledgers. Queryable while idle, during execution and after NBT restore.
 * The host remains responsible for admission checks and cycle protection.
 *
 * @since 1.2.0
 */
public interface AelisCpuExecutionOwner {
    boolean aelis$ownsExecution();
}
