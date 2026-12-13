---
status: accepted
---

# Preserve ORDS descendants during property edits

Editing a Module or Template must preserve its existing descendants and detect intervening database changes before saving. Oracle's `ORDS.DEFINE_MODULE` and `ORDS.DEFINE_TEMPLATE` can replace child definitions, so a simple redefine operation is unsafe; the plugin must use a verified preservation strategy and stop on conflicts rather than silently losing or overwriting resources.
