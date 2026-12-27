# DevOS Agent Permissions

All tool calls pass through `PermissionGateway` outside the AI model before execution.

| Tool | Risk Level | Assistant | Copilot | Research |
| --- | --- | --- | --- | --- |
| `search_web`, `open_url`, `list_tabs`, `read_page`, `extract_links`, `extract_table`, `compare_pages`, `summarize_content`, `search_local_files`, `get_download_status` | `LOW` | Denied | Approval required | Allowed (public HTTPS only) |
| `create_note`, `save_article`, `export_report` | `MEDIUM` | Denied | Approval required | Allowed inside approved task |
| `request_download`, `fill_form_field`, `submit_form`, `delete_file` | `HIGH` | Denied | Approval required | Approval required |

Guardrails:
- Arbitrary JavaScript execution, shell commands, password/cookie/OTP access, and CAPTCHA bypassing are excluded from `ToolRegistry`.
- Step budget (`maxSteps`), time budget (`maxDurationMs`), repeat detection (`maxRepeatPerAction`), and optional domain allowlists are enforced deterministically.
- Every tool call and decision is recorded in `AgentAuditLog` (persisted to `agent_audit` in regular mode).
