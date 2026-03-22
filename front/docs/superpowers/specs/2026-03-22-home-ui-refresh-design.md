# Home UI Refresh Design (2026-03-22)

## 1. Background

This project is a Kotlin Multiplatform learning app with Compose UI.
The user requested a homepage UI refresh for competition demo quality.
The request explicitly requires:

- Keep all existing feature points.
- Keep current information arrangement and module order.
- Keep interaction paths and behavior.
- Only improve visual quality and consistency.

## 2. Scope

### In Scope

- Visual refresh of Learning Home page.
- Global visual tokens used by Home page (theme/style tokens).
- Compose UI appearance changes only (colors, spacing, typography hierarchy, corners, elevation, subtle motion tuning).

### Out of Scope

- Any feature addition/removal.
- Any business logic/data flow changes.
- Any route/navigation behavior changes.
- Any API/StateHolder/ViewModel behavior changes.
- Reordering Home modules.

## 3. Product Goal

Target style is "premium education product".
This is for a computer design competition demo, so the design should be:

- Professional and polished.
- Readable and stable in live presentation.
- Visually elevated without flashy over-animation.

## 4. Constraints and Non-Regression Rules

1. Existing module semantics remain unchanged.
2. Existing Home content sequence remains unchanged.
3. Existing click destinations and actions remain unchanged.
4. Existing loading/error/success state behavior remains unchanged.
5. Any changes must remain compatible with current KMP + Compose setup.

## 5. Chosen Approach

Chosen approach: **Home refinement + global visual tokens**.

Why:

- Better visual lift than token-only skinning.
- Lower regression risk than full re-layout.
- Meets demo quality goal while preserving implementation structure.

## 6. Design System Update

## 6.1 Color Direction

- Keep existing blue/teal brand direction.
- Reduce saturation in large surfaces.
- Increase neutral surface layering for premium depth.
- Preserve strong contrast for key metrics and important status text.

## 6.2 Shape and Elevation

- Unify corner radius set to three levels: 12 / 16 / 20.
- Replace heavy shadows with light elevation + subtle border contrast.
- Keep cards visually separated through tone/layering first, shadow second.

## 6.3 Spacing Rhythm

- Standardize spacing rhythm to 8dp scale.
- Align outer content spacing and inner card spacing to avoid visual noise.
- Normalize section gaps and card padding across Home modules.

## 6.4 Typography Hierarchy

- Strengthen title/body/meta hierarchy while keeping existing text content.
- Make key numbers and section headers more intentional.
- Keep secondary metadata readable but quieter than primary content.

## 6.5 Motion Policy

- Keep current transitions where already useful.
- Normalize durations to ~160-220ms for consistency.
- Prefer fade and slight movement over large positional animation.

## 7. Home Module Visual Refactor Plan

The following modules keep function and order unchanged; only appearance is refined.

1. **MainSummaryStrip**
   - Convert current top block into cleaner "header info card".
   - Improve state label clarity for current space + D-Day.
   - Keep refresh and space-switch actions unchanged.

2. **LearningHeroCard**
   - Strengthen visual hierarchy for "Today Plan".
   - Unify metric mini-cards style.
   - Reduce ticker visual noise while preserving all current content.

3. **MixedSizeCards**
   - Keep large countdown metric but rebalance typography contrast.
   - Align right-side stat cards with unified density and spacing.
   - Preserve all existing countdown semantics and values.

4. **WeakPointsCard**
   - Improve row alignment and progress readability.
   - Preserve ranking and counts exactly as now.

5. **RecommendationFlowCard**
   - Keep priority emphasis but use more restrained premium styling.
   - Improve scanability for tag/question/reason grouping.

## 8. Technical Change Map

Primary files:

- `composeApp/src/commonMain/kotlin/org/example/front/ui/theme/EduTheme.kt`
- `composeApp/src/commonMain/kotlin/org/example/front/pages/common/LearningUiStyle.kt`
- `composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageComponents.kt`
- `composeApp/src/commonMain/kotlin/org/example/front/pages/main/MainPageScreen.kt` (minimal container tweaks only if needed)

No logic-layer changes in:

- Route/StateHolder/ViewModel/Network/Store classes.

## 9. Verification Plan

1. Build validation:
   - Compile `:composeApp`.

2. Behavior parity checks:
   - Home loading/error/success rendering flow.
   - Refresh action behavior.
   - Space switch entry behavior.
   - Recommendation list rendering behavior.
   - Today task ticker behavior.

3. Visual QA checks:
   - Token consistency across Home modules.
   - Spacing/corner/elevation consistency.
   - Typography hierarchy consistency.
   - Light/dark theme readability.

## 10. Risks and Mitigations

- Risk: visual polish introduces accidental spacing regressions.
  - Mitigation: define shared spacing tokens and apply systematically.

- Risk: typography updates reduce readability for dense content.
  - Mitigation: review each card against primary/secondary text hierarchy.

- Risk: animation tuning feels inconsistent across sections.
  - Mitigation: normalize durations and keep a small set of transition styles.

## 11. Acceptance Criteria

The design is accepted when:

1. All existing Home modules and behaviors remain intact.
2. Home visual quality is clearly upgraded to premium education product style.
3. No feature path or logic behavior changes are introduced.
4. `:composeApp` compiles successfully after implementation.
