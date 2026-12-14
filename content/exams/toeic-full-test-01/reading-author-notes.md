# Original Full Test 1 — Reading author notes

Draft only. Original text authored specifically for this project. No ETS/commercial questions, external passage corpus or network/provider material was copied. Fictional businesses, people, addresses and reserved .example e-mails are used. No DB import, media creation/upload, publication or application start was performed. This file is not editorial or rights-review approval and is not a calibrated ETS score instrument.

## Inventory
- Part 6: 4 groups, Q131–146, four blanks each, including one sentence selection per group.
- Part 7: 15 groups, Q147–200: ten singles with 2/2/2/2/3/3/3/4/4/4 questions (29 total), two doubles with five each, three triples with five each.
- Reading total: 19 groups, 70 questions. Four nonempty A–D choices, one key and Vietnamese explanation per question. Key counts: {"C":18,"A":16,"D":18,"B":18}.
- Multiple documents are explicitly labeled in the single passage field for engine compatibility. Positions are zero-based per Part. Source keys p6_01..p6_04 and p7_01..p7_15 are stable within this draft.
- audioUrl, imageUrl and transcript are null: reading material does not claim any produced media.

## Editorial checks pending
- Independent English/Vietnamese review, answer uniqueness, distractor plausibility, full-test timing and target-difficulty pilot remain required. Everyday business contexts aim at basic/intermediate reasoning; no 450–750 score calibration is claimed.
- Preserve numbered Part 6 blanks. Q174 is the Part 7 sentence-insertion item: preserve [1]..[4] markers and explicit option wording.
- Cross-document questions include current-vs-requested locations, invoice arithmetic, dates, capacity and travel time; ensure renderer preserves document headings and schedules.
- Merge with Parts 1–5 draft and run canonical Java/Python full-bundle validators. This fragment alone is not a Full Test bundle and must not be marked reviewed/published automatically.

## Author structural verification
Read-only Node checks passed for 19 unique groups, contiguous Q131–200, zero-based positions within each Part, four A–D nonempty options, valid keys, nonempty Vietnamese explanations, all Part 6 blank markers and one sentence-selection item per Part 6 group. Part 7 group counts match the requested 29+10+15 split. This verification is structural; it does not replace independent editorial review.

## Independent review corrections and frozen option order
- Q133: replaced ambiguous “unless” distractor with “following”; the sole grammatical completion is “until”. Explanation now explicitly distinguishes clause construction.
- Re-permuted all 70 questions using deterministic xorshift32 seed 0x52654139. A shuffled target-key inventory preserves A16/B18/C18/D18 while removing the previous repeating four/eight-question key pattern. Rejection sampling additionally excludes three identical keys in a row, a two-key block repeated three times, and adjacent identical four/eight-key blocks. Distractors are also shuffled.
- Verified every correct answer TEXT and complete option-text inventory remained unchanged after permutation (except the deliberate Q133 distractor correction). Numbering/groups/passage material unchanged. Explanations use answer words/context rather than option letters and remain valid.
- Frozen key sequence (Q131–200): ADDBBACBDCAABCDCBBDBDBAADCDACBCBBACCDDBACBCACDADDAACBBCDBACBBADCADCDDC. This is private author material, not a learner catalog field.
