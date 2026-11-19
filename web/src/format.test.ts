import { describe, expect, it } from "vitest";
import { barPosition, groupLabel, offsetOf, pct, pValue, stratumLabel } from "./format";

describe("format", () => {
  it("writes rates, p-values and missing values", () => {
    expect(pct(0.7831)).toBe("78.3%");
    expect(pct(null)).toBe("–");
    expect(pValue(0.9598)).toBe("0.960");
    expect(pValue(0.00001)).toBe("< 0.001");
  });

  it("labels groups, including the missing-key group", () => {
    expect(groupLabel({ key: { lan: true, tier: "S" } })).toBe("lan = true, tier = S");
    expect(groupLabel({ key: null })).toBe("key missing in the data");
  });

  it("labels open and closed Elo strata", () => {
    expect(stratumLabel({ elo_gap: { from: null, to: -200 } })).toBe("below -200");
    expect(stratumLabel({ elo_gap: { from: 0, to: 50 } })).toBe("0 to +50");
    expect(stratumLabel({ elo_gap: { from: 200, to: null } })).toBe("+200 or more");
  });

  it("clamps bar positions", () => {
    expect(barPosition(1.2)).toBe(100);
    expect(barPosition(-0.1)).toBe(0);
    expect(barPosition(0.25)).toBe(25);
  });

  it("maps 1-based line and column to an offset, clamped to the line", () => {
    const text = "series bo3\nmeasure winner = map[3].winner";
    expect(offsetOf(text, 1, 1)).toBe(0);
    expect(offsetOf(text, 2, 1)).toBe(11);
    expect(text.slice(offsetOf(text, 2, 18))).toBe("map[3].winner");
    expect(offsetOf(text, 1, 99)).toBe(10);
    expect(offsetOf(text, 9, 1)).toBeLessThanOrEqual(text.length);
  });
});
