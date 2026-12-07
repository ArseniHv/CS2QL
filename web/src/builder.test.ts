import { describe, expect, it } from "vitest";
import { buildQuery, initialValues, isoDate, questionParts, team, TEMPLATES, whole } from "./builder";

describe("question builder", () => {
  it("quotes team names and escapes quotes and backslashes", () => {
    expect(team("Vitality")).toBe('"Vitality"');
    expect(team(" Team Spirit ")).toBe('"Team Spirit"');
    expect(team('Say "hi"')).toBe('"Say \\"hi\\""');
    expect(team("a\\b")).toBe('"a\\\\b"');
  });

  it("keeps numbers whole and in range, and dates in ISO form", () => {
    const slot = { key: "n", kind: "number" as const, label: "n", initial: "3", min: 2, max: 15 };
    expect(whole("7", slot)).toBe("7");
    expect(whole("99", slot)).toBe("15");
    expect(whole("abc", slot)).toBe("3");
    const date = { key: "d", kind: "date" as const, label: "d", initial: "2025-01-01" };
    expect(isoDate("2024-06-30", date)).toBe("2024-06-30");
    expect(isoDate("30/06/2024", date)).toBe("2025-01-01");
  });

  it("builds every template with its starting values, and fills every placeholder", () => {
    for (const t of TEMPLATES) {
      const q = buildQuery(t, initialValues(t));
      expect(q).not.toContain("undefined");
      expect(q).toMatch(/^(series|maps)\b/);
      const parts = questionParts(t);
      expect(parts.filter((p) => "slot" in p)).toHaveLength(t.slots.length);
    }
  });

  it("puts the chosen values into the query", () => {
    const h2h = TEMPLATES.find((t) => t.id === "head-to-head")!;
    expect(buildQuery(h2h, { team: "Team Vitality", rival: "Team Spirit" })).toBe(
      'series where teams = {"Team Vitality", "Team Spirit"}\nmeasure winner = "Team Vitality"');
    const streak = TEMPLATES.find((t) => t.id === "streak")!;
    expect(buildQuery(streak, { streak: "100" })).toContain("streak(t) >= 15");
  });
});
