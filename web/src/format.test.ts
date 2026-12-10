import { describe, expect, it } from "vitest";
import { barPosition, groupLabel, namedTeamPov, offsetOf, pct, pValue, readVerdict, stratumLabel, unit } from "./format";

describe("format", () => {
  it("reads each kind of engine verdict without judging it again", () => {
    const higher = readVerdict("higher than the coin-flip baseline of 75.0%; chance alone rarely gives a gap this large (p < 0.0001)");
    expect(higher.reading).toBe("higher");
    expect(higher.title).toBe("Clearly higher than chance would give");
    expect(higher.sentence).toBe("Higher than the coin-flip baseline of 75.0%; chance alone rarely gives a gap this large (p < 0.0001).");
    const lower = readVerdict("lower than the strength-expected rate of 55.9%; chance alone rarely gives a gap this large (adjusted p = 0.0021). The strength rate itself overstates favourites in series results by about 2 points (W111)");
    expect(lower.reading).toBe("lower");
    expect(lower.strength).toBe(true);
    expect(lower.title).toBe("Clearly lower than what ratings expect");
    expect(lower.sentence.endsWith("by about 2 points.")).toBe(true);
    expect(readVerdict("consistent with the coin-flip baseline of 50.0%").title).toBe("No clear difference from chance");
    const unclear = readVerdict("no clear sign of a difference from the strength-expected rate of 66.5%: the gap");
    expect(unclear.reading).toBe("no-difference");
    expect(unclear.title).toBe("No clear difference from what ratings expect");
    expect(readVerdict("no baseline: the model and the query disagree").reading).toBe("none");
    expect(readVerdict("consistent with the coin-flip baseline of 50.0%").short).toBe("no clear difference");
  });

  it("names rows by what they are", () => {
    expect(unit("series", true)).toBe("series");
    expect(unit("series", false)).toBe("team results");
    expect(unit("maps", false)).toBe("maps");
  });

  it("writes rates, p-values and missing values", () => {
    expect(pct(0.7831)).toBe("78.3%");
    expect(pct(null)).toBe("–");
    expect(pValue(0.9598)).toBe("0.9598");
    expect(pValue(0.0001)).toBe("0.0001");
    expect(pValue(0.00001)).toBe("< 0.0001");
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
  it("finds a named pov team but not a role", () => {
    expect(namedTeamPov("series\npov t = MOUZ\nmeasure winner = t")).toBe("MOUZ");
    expect(namedTeamPov('series\npov t = "Team \\"X\\""\nmeasure winner = t')).toBe('Team "X"');
    expect(namedTeamPov("series\npov t = any\nmeasure winner = t")).toBeNull();
    expect(namedTeamPov("series bo3\npov t = map[2].winner\nmeasure map[3].winner = t")).toBeNull();
    expect(namedTeamPov("series bo3\nmeasure winner = map[1].winner")).toBeNull();
  });

  it("keeps warning codes out of the sentence", () => {
    expect(readVerdict("consistent with the strength-expected rate of 63.7%. The strength rate itself overstates favourites in series results by about 2 points (W111)").sentence)
      .toBe("Consistent with the strength-expected rate of 63.7%. The strength rate itself overstates favourites in series results by about 2 points.");
  });
});
