# LatexToHtmlV3 — Declarative Rendering Specification

## Proposal for architectural review

Please review the following proposal against the current implementation, the existing architecture DSL and our previous discussions.

Do not implement anything yet. Identify inconsistencies, omissions, unnecessary complexity and any existing functionality which this proposal fails to recognise.

The intention is to consolidate our architecture, not to redesign the application again.

## 1. Fundamental principles

The objective is to convert existing mathematical LaTeX documents into responsive HTML, not to implement a TeX interpreter.

We recognise three principal mechanisms for dealing with LaTeX commands:

- Handling by existing Java methods.
- Declarative rendering using HTML templates.
- Expansion of LaTeX macro definitions.

Where a command has a declarative rendering definition, we are interested in its semantic purpose rather than the mechanism by which LaTeX implements it.

For example, we should render a numbered solution directly rather than attempt to reproduce the LaTeX list machinery used to implement it.

Wherever possible, accommodating a new publication should involve modifying QJson and CSS files rather than modifying Java code.

We should not introduce additional mechanisms without a demonstrated requirement.

## 2. Lookup dictionaries

Retain the existing lookup hierarchy:

1. mathSymbols
2. ldsRender
3. latexRegistry
4. macroExpansion

A successful lookup terminates the search.

This principle applies equally to ordinary commands and environments, and must be observed by both PreProcess and Convert.

In particular, PreProcess must not investigate the underlying macro definition of a command which has already been recognised in one of the higher-priority dictionaries.

The definition index remains a valuable resource for identifying unfamiliar commands and obtaining macro definitions. It is not an instruction to expand every definition encountered.

## 3. Loading ldsRender

The system rendering definitions are held in:

`src/reference/lds-render.qjson`

The project-specific rendering definitions are held in:

`<project>/lds-render.qjson`

Both files are loaded into the same HashMap, with the project file loaded second.

Consequently, a project definition replaces the corresponding system definition in its entirety.

There is no field-by-field merging of definitions.

The project rendering file is a permanent project input. It must never be automatically overwritten.

Use the agreed filename consistently. Do not introduce alternative filenames or legacy compatibility mechanisms.

## 4. Entry types

The proposed rendering dictionary supports three entry types:

| Type | Purpose |
|---|---|
| HTML | Declarative rendering of a command or environment |
| counter | Definition of a named document counter |
| IGNORE | Project-specific or system-wide suppression of a command |

The introduction of IGNORE into ldsRender is proposed because some commands can safely be ignored in a particular project but cannot necessarily be ignored globally.

For example, where we directly render the solution environment, the declarations which establish its underlying LaTeX lists may be ignored.

This does not imply that all uses of newlist and setlist in other documents can safely be ignored.

Counter entries are configuration entries, not LaTeX commands.

## 5. HTML entry fields

The proposed fields for an HTML entry are:

| Field | Meaning |
|---|---|
| type | HTML |
| args | Argument collection specification |
| body | Body collection specification |
| scope | Scope of a declaration |
| step | Name of a counter to increment |
| number | Pattern defining the reference number |
| template | HTML rendering template |

Only type and template are necessarily required.

Existing argument and body collection conventions should be retained. Do not introduce a second argument collection mechanism.

The args field defaults to an empty argument list.

The body, scope, step and number fields are optional.

Example:

```
\textbf: {
    type: HTML,
    args: [text],
    template: `<strong>#1</strong>`
}
```

An environment:

```
\solution: {
    type: HTML,
    args: [optional-text],
    body: environment,
    step: solni,
    number: `$solni`,
    template: `<div class="solution"><strong>$number.</strong> <strong>#1</strong> #body</div>`
}
```

The environment body is collected and recursively converted.

The underlying LaTeX definition of solution is not expanded.

## 6. Counter definitions

Counters are independent of the commands which use them.

Example:

```
solni: {
    type: counter,
    init: 1,
    format: arabic
}
```

Counter names do not require a leading backslash because they are not LaTeX commands.

The fields are:

| Field | Meaning | Default |
|---|---|---|
| type | counter | Required |
| init | Value displayed on the first increment | 1 |
| format | Number formatting | arabic |
| parent | Counter whose increment resets this counter | None |

The supported formats are:

- arabic
- roman
- Roman
- alph
- Alph

Counter definitions are immutable configuration. Actual counter values belong to the state of an individual conversion.

At the start of conversion, each counter is set to init minus one.

Stepping a counter increments it before its value is used.

Thus a counter with init: 1 produces 1 on its first use.

A counter persists throughout conversion unless explicitly reset by the counter mechanism.

There is no need for a resume field. Persistence is the default behaviour.

## 7. Parent counters

A counter may have a parent.

For example:

```
chapter: {
    type: counter,
    init: 1
},
section: {
    type: counter,
    init: 1,
    parent: chapter
},
subsection: {
    type: counter,
    init: 1,
    parent: section
}
```

Stepping chapter resets section and subsection to their respective initial states.

Stepping section resets subsection.

The proposal is that resets operate recursively on descendants, not merely on immediate children.

Counter definitions must be validated to ensure that:

- Every named parent exists.
- Every counter named in a step field exists.
- There are no circular parent relationships.

The parent relationship controls resetting only. It does not automatically determine how the counter is displayed.

Display numbering is determined by the number pattern or template.

## 8. Shared counters

Several commands may step the same counter.

For example:

```
theoremNumber: {
    type: counter,
    parent: chapter
},
\theorem: {
    type: HTML,
    body: environment,
    step: theoremNumber,
    number: `$chapter.$theoremNumber`,
    template: `<div class="theorem"><strong>Theorem $number.</strong> #body</div>`
},
\lemma: {
    type: HTML,
    body: environment,
    step: theoremNumber,
    number: `$chapter.$theoremNumber`,
    template: `<div class="lemma"><strong>Lemma $number.</strong> #body</div>`
}
```

This produces, for example:

Theorem 2.1

Lemma 2.2

Theorem 2.3

If a publication requires independent numbering sequences, separate counters are defined.

No Java changes should be necessary.

## 9. Named variables and substitution

The rendering language supports the following substitutions:

| Expression | Meaning |
|---|---|
| #1 to #9 | Collected command arguments |
| #body | Collected body |
| $counterName | Formatted value of the named counter |
| $number | Evaluated number pattern for this rendering instance |
| $include(#n) | Inline SVG inclusion using filename argument n |

For example:

```
\section: {
    type: HTML,
    args: [text],
    step: section,
    number: `$chapter.$section`,
    template: `<h2>$number #1</h2>`
}
```

Named variables must be recognised as complete tokens. Substituting $chapter must not inadvertently substitute part of $chapterTitle.

Substitution must not be implemented as repeated unrestricted string replacement over the completed HTML.

In particular:

- Inserted argument content must not subsequently be interpreted as template syntax.
- Inserted SVG content must not be scanned for template variables.
- Literal text and generated HTML must not be accidentally reprocessed as LaTeX.
- Filename arguments must be retained in their original form for asset resolution.

The template is interpreted, and its substitution values are inserted into the result.

Unknown template variables constitute configuration errors.

There is no requirement at present for general-purpose variables, arithmetic expressions, conditional rendering or a scripting language.

## 10. The number field

The number field defines the semantic reference number associated with a rendering instance.

It should contain the number itself, not HTML formatting.

For example:

```
number: `$chapter.$section`
```

Rather than:

```
number: `<strong>$chapter.$section.</strong>`
```

Formatting belongs in the template.

This distinction is important because the same reference number will subsequently be used by label and ref.

A theorem may be displayed as:

Theorem 3.7.

But its reference number is simply:

3.7

The number field is evaluated after stepping the relevant counter.

If a number field is absent, $number is empty.

The existing registry number field should not be used to establish a second numbering mechanism.

## 11. Rendering sequence

For an HTML rendering entry, the proposed processing sequence is:

1. Collect the arguments.
2. Collect the body, where applicable.
3. Step the named counter, if specified.
4. Reset any descendant counters.
5. Evaluate the number pattern.
6. Establish the rendering instance's counter values and reference context.
7. Recursively convert textual arguments and body content.
8. Evaluate the template.
9. Return the resulting HTML.

The rendering instance must retain its own numbering context while its arguments and body are being converted.

This is important where the body contains another numbered environment.

For example, a theorem containing a numbered equation must not acquire the equation's reference number.

Similarly, if an environment contains another environment which steps the same counter, the outer environment must retain the number allocated when it was entered.

The implementation should use the existing conversion structure wherever possible.

## 12. Starred commands

A starred command may have a separate rendering definition.

For example:

```
\chapter: {
    type: HTML,
    args: [text],
    step: chapter,
    number: `$chapter`,
    template: `<h1>$number #1</h1>`
},
\chapter*: {
    type: HTML,
    args: [text],
    template: `<h1>#1</h1>`
}
```

There must be no universal rule that a starred command cannot increment a counter.

The meaning of a star depends on the particular command.

The presence or absence of step in the applicable rendering definition determines whether a counter is incremented.

Retain the existing starred-command recognition mechanism, subject to reviewing its treatment of existing star arguments and starred environments.

The chapter example above is illustrative. The actual argument specification must accommodate any optional short-title argument used by the source documents.

## 13. Group-scoped declarations

Some LaTeX commands are declarations rather than commands taking a textual argument.

For example:

```
{\larger[3] Intermediate Mathematical Challenge}
```

The larger command applies to the remaining content within the enclosing group.

The proposed rendering definition is:

```
\larger: {
    type: HTML,
    args: [optional-text],
    scope: group,
    template: `<span class="larger">#body</span>`
}
```

Other examples include:

```
\bfseries: {
    type: HTML,
    scope: group,
    template: `<strong>#body</strong>`
},
\sffamily: {
    type: HTML,
    scope: group,
    template: `<span class="sans-serif">#body</span>`
}
```

The group-scoped mechanism must respect nested braces and must not consume content beyond the enclosing group.

It must also accommodate multiple declarations in the same group.

For example:

```
{\bfseries\sffamily Some text}
```

Both declarations apply to Some text.

We should review whether the existing group processing can accommodate this mechanism without introducing another scanner.

The initial implementation need not reproduce every possible LaTeX font-size adjustment. The CSS classes can establish sensible screen-based defaults.

## 14. SVG inclusion

Retain the existing expression:

```
$include(#n)
```

The referenced argument must be a filename argument.

The function inserts the actual SVG element into the generated HTML. It does not produce an img element referring to an external SVG file.

For example:

```
\includegraphics: {
    type: HTML,
    args: [optional-text, filename],
    template: `$include(#2)`
}
```

Where the source filename does not have an SVG extension, the converter looks for the corresponding SVG copy.

Examples:

```
figures/diagram
figures/diagram.pdf
figures/diagram.svg
```

All resolve to:

```
figures/diagram.svg
```

The same principle applies to JPEG filenames where an SVG equivalent has been prepared.

Asset preparation and asset inclusion are separate operations. The template mechanism should not itself undertake PDF-to-SVG or JPEG-to-SVG conversion.

The existing project-path restrictions and SVG validation should be retained and reviewed for safe inline inclusion.

A missing or invalid SVG is an asset error and must be reported explicitly.

It must not be silently discarded.

## 15. Side figures

The rendering of side figures is declarative.

For example:

```
\sidefigure: {
    type: HTML,
    args: [optional-text, filename],
    body: environment,
    template: `<div class="sidefigure"><div class="sidefigure-text">#body</div><div class="sidefigure-img">$include(#2)</div></div>`
}
```

The starred form can have the same definition or a different definition where required.

The positioning and sizing of the figure are controlled by CSS.

There is no requirement to reproduce the original LaTeX minipage structure.

A project can override this definition to produce larger, centred figures or a different responsive arrangement.

## 16. IGNORE entries

An IGNORE entry must still specify any arguments or body which need to be collected.

For example:

```
\newpage: {
    type: IGNORE
}
```

Ignoring a command means that the command and its collected arguments produce no output.

However, ignoring an environment raises a separate question: in some cases its body must be retained and converted, while in other cases its body must be discarded.

For example, ignoring the presentation semantics of center must not discard its textual content.

We should retain the existing mechanism for distinguishing these cases if one already exists.

Otherwise, please propose the smallest explicit extension necessary.

There must be no ambiguity about whether document content is being retained or discarded.

## 17. Labels and references

This capability is essential for rendering mathematical books, although it need not be completed before the first successful rendering of the IMC solutions.

A numbered rendering instance establishes a reference context containing its semantic number and HTML anchor.

A label associates its name with the appropriate reference context.

For example:

```
\begin{theorem}
\label{thm:fundamental}
...
\end{theorem}
```

A subsequent reference:

```
\ref{thm:fundamental}
```

Produces the appropriate number and a link to the corresponding HTML anchor.

The converter must support forward references.

The proposal is to collect labels during conversion and resolve references in a final pass.

Reference placeholders must be distinguishable from ordinary document content.

Duplicate labels and unresolved references must be reported.

We should not introduce additional reference mechanisms until we encounter actual requirements in the book.

## 18. Validation and diagnostics

Distinguish between:

- Invalid rendering definitions.
- Unrecognised LaTeX commands.
- Argument or body collection errors.
- Macro expansion errors.
- Missing or invalid assets.
- Unresolved references.

Configuration errors should be detected before conversion wherever possible.

Macro expansion must have protection against circular definitions and uncontrolled recursion.

The diagnostic output should identify the originating command and source location wherever available.

Zero unrecognised commands is not sufficient evidence of successful conversion.

We must also establish that no meaningful document content has been lost.

## 19. Proposed implementation sequence

### Stage 1 — Consolidate the architecture

Review and amend the existing preprocessor.txt and conversion.txt architecture DSL files.

Remove superseded proposals.

Ensure that both documents describe the same lookup hierarchy and the same rendering dictionary contract.

Do not introduce a separate architecture specification which will subsequently diverge from the existing DSL.

### Stage 2 — Complete the declarative rendering mechanism

Implement or complete:

- Counter definitions and conversion state.
- Counter stepping and descendant resets.
- Named variable substitution.
- Number patterns.
- Direct environment rendering.
- Group-scoped declarations.
- SVG sibling resolution.
- Project-specific IGNORE entries.

Reuse existing code where it already provides the required functionality.

### Stage 3 — Prepare the IMC solutions project

Create or amend its project-specific lds-render.qjson.

Provide direct definitions for solution, the required unit commands and any other commands which should not be expanded.

Suppress the redundant LaTeX machinery associated with those direct definitions.

Prepare the necessary SVG assets separately.

### Stage 4 — Render the complete IMC solutions

Initially retain the existing mathematical placeholders.

Verify:

- All solutions are present.
- Solution numbering is correct.
- Answer letters are correct.
- All textual content is present.
- Text styling is appropriate.
- Figures are included.
- There are no unexplained conversion errors.

Missing assets must be distinguished from unrecognised commands.

### Stage 5 — Reconnect mathematical rendering

Replace the mathematical placeholders with the existing mathematical rendering engine.

Verify the actual rendered mathematical content against the original PDF.

### Stage 6 — Render the book

Implement labels, anchors and reference resolution.

Attempt conversion of the actual book.

Introduce additional generic capabilities only where the book demonstrates a requirement.

### Stage 7 — Presentation

Refine the HTML templates and CSS.

Verify the result at desktop and phone widths.

Do not attempt to reproduce print pagination in the responsive HTML.

## 20. Requested review

Please review this proposal before undertaking any implementation.

In particular:

1. Identify functionality already implemented which the proposal unnecessarily describes as new work.
2. Identify conflicts with the current architecture DSL.
3. Identify deficiencies in the proposed rendering language.
4. Review the counter and reference-context semantics.
5. Review argument collection and group-scoped declarations.
6. Identify any unnecessary complexity.
7. Identify any requirements of the IMC solutions which remain unaddressed.
8. Recommend the smallest set of changes necessary to achieve the proposed architecture.

We want a consolidated, comprehensible architecture with a small number of well-defined generic mechanisms.

We do not want another proliferation of classes, helper methods, registries or special-purpose rendering mechanisms.

Please respond with your architectural assessment and proposed amendments. Do not modify the code or architecture files until we have agreed the specification.