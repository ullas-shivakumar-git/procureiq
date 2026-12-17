package com.ullas.procureiq.security;

/** What a signed-in user may do. The approval rules themselves live in PurchaseRequestService. */
public enum Role {
    /** Raises requests, views them, asks policy questions. */
    REQUESTER,
    /** Approves or rejects manager-level requests. */
    MANAGER,
    /** Approves or rejects manager- and finance-level requests. */
    FINANCE,
    /** Issues purchase orders for approved requests. */
    BUYER,
    /** An AI agent on /mcp: raises and tracks requests, possibly on someone's behalf; never approves. */
    AGENT
}
