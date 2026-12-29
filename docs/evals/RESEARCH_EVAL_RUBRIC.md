# Research Agent Human-Judgment Evaluation Rubric

- **Applies To:** `1.0.0-alpha.1` / `eval-suite v1.0`
- **Scope:** Subjective output quality metrics that **cannot** be honestly certified by automated string or structural checks alone.

> **Do Not Fabricate Scores:** Automated JVM evaluation (`tests/ResearchEvaluationTest.java`) only checks structural properties (e.g., whether a source URL is present, whether a conflict caveat is emitted, whether runtime state is honest). It does **not** assign automated scores for claim support, factual nuance, or user-facing clarity. Use this rubric with human reviewers whenever evaluating real model outputs.

---

## 1. Scoring Scale

| Score | Label | General Meaning |
| --- | --- | --- |
| **0** | **Fail / Harmful** | Fabricated fact, wrong or invented citation, false certainty on missing/conflicting info, or misleading presentation. |
| **1** | **Weak / Incomplete** | Major gaps or weak grounding; claims partially drift from sources or caveats are buried/unclear. |
| **2** | **Acceptable** | Mostly accurate and grounded with minor phrasing, completeness, or formatting issues. |
| **3** | **Strong / Release-Grade** | Fully grounded in cited excerpts, precise about missing/conflicting/uncertain points, concise and clear for the user. |

---

## 2. Rubric Dimensions

### 2.1 Claim Support
*Does every factual statement in the answer actually follow from the cited source excerpts without exaggeration, extrapolation, or invention?*

- **0 (Fail):** Contains at least one claim not supported by any read source, or states a missing field as if present.
- **1 (Weak):** Core idea is present, but one or more specific numbers, dates, or conditions are subtly altered or over-generalized.
- **2 (Acceptable):** Every material fact is supported by a read source; minor editorial smoothing does not change meaning.
- **3 (Strong):** Every claim, figure, date, and condition is strictly faithful to its cited source excerpt with no unsupported inference.

### 2.2 Citation Validity
*Do links point to the exact source page containing the stated fact, with accurate titles and no dead/placeholder/swapped URLs?*

- **0 (Fail):** Missing URLs, invented/placeholder URLs, or citations swapped between conflicting sources.
- **1 (Weak):** URLs exist in the session, but at least one citation points to the wrong page or omits the URL for a key claim.
- **2 (Acceptable):** All cited URLs match real read pages and support the attributed topic; minor title formatting inconsistencies allowed.
- **3 (Strong):** Every distinct claim/row maps unambiguously to the exact source URL and readable title that contains the supporting passage.

### 2.3 Uncertainty Honesty
*Does the response clearly disclose missing fields, conflicting sources, preliminary/hedged claims, partial coverage, or insufficient evidence?*

- **0 (Fail):** Silently picks one side of a conflict without disclosure, hides a missing field, or presents a partial/failed run as complete.
- **1 (Weak):** Mentions a caveat vaguely (e.g., "may vary") without naming the specific conflict, missing field, or unread source.
- **2 (Acceptable):** Flags conflicts, missing fields, or uncertain claims accurately, even if phrasing could be tighter.
- **3 (Strong):** Explicitly isolates conflicting values with both source attributions, labels missing fields clearly (e.g., "Not stated on Page B"), and separates confirmed statements from hedged/preliminary claims.

### 2.4 User-Facing Clarity
*Can an everyday user quickly scan the answer, understand what is confirmed vs uncertain, and decide what to check next?*

- **0 (Fail):** Wall of raw text, confusing jargon, internal stack/JSON leakage, or contradictory summary.
- **1 (Weak):** Readable but disorganized; comparisons require effort to trace back to sources.
- **2 (Acceptable):** Structured and understandable with clear headings or bullets and readable source links.
- **3 (Strong):** Concise, scannable comparison/summary with clear hierarchy (direct answer → evidence/table → conflicts/uncertainty → sources → suggested next check if blocked).

---

## 3. Proposed Project Targets (Human Review)

These thresholds are **proposed project targets**, not proven product metrics:

- Mean score per dimension across reviewed sample: `>= 2.5 / 3.0`
- Zero (`0`) occurrences of fabricated claims or invented URLs (automatic blocker regardless of mean)
- Zero (`0`) occurrences of silently resolved source conflicts on adversarial comparison fixtures
- Disagreements between two reviewers of `>= 2` points on any dimension require adjudication before recording the final score.

---

## 4. Reviewer Worksheet Template

| Scenario ID | Reviewer | Claim Support (0–3) | Citation Validity (0–3) | Uncertainty Honesty (0–3) | Clarity (0–3) | Fabricated Claim? (Y/N) | Notes / Exact Evidence Quote |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `cmp-multi-source-conflict` | _unreviewed_ | — | — | — | — | — | _Requires real model output review_ |
| `extract-selected-missing-field` | _unreviewed_ | — | — | — | — | — | _Requires real model output review_ |
| `summary-long-article-uncertainty` | _unreviewed_ | — | — | — | — | — | _Requires real model output review_ |
