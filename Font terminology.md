## Font terminology

| Term | Definition |
|---|---|
| Glyph | The visual representation of a character in a particular font. |
| Outline | The set of curves and lines defining the shape of a glyph. |
| Origin | The reference coordinate (0,0) from which the glyph is drawn. |
| Baseline | The horizontal reference line on which characters sit. |
| Advance width | The horizontal distance from the current glyph's origin to the next glyph's origin, before any kerning adjustments. |
| Bounding box (bbox) | The smallest rectangle enclosing the entire glyph outline, defined by xmin, ymin, xmax and ymax. |
| Ink width | The actual visible width of the glyph: xmax − xmin. |
| Left side bearing (LSB) | The horizontal distance from the origin to the leftmost ink. May be negative. |
| Right side bearing (RSB) | The advance width minus xmax. May be negative. |
| Overhang | The portion of the glyph extending beyond its logical advance boundaries. |
| Height | The distance that the glyph extends above the baseline. |
| Depth | The distance that the glyph extends below the baseline. |
| Ascender | The part of a lowercase letter extending above the x-height, as in b, d and h. |
| Descender | The part of a letter extending below the baseline, as in g, p and y. |
| X-height | The height of a lowercase x, representing the typical height of lowercase letters without ascenders. |
| Cap height | The nominal height of uppercase letters above the baseline. |
| Em | The reference unit used to scale a font to the requested font size. |
| Units per em | The number of internal design units corresponding to one em. In XITS this is 1000. |
| Design unit | The internal unit of measurement used for glyph coordinates and font metrics. |
| Kerning | An adjustment to the spacing between particular pairs of glyphs. |
| Mathematical kerning | Height-dependent horizontal spacing adjustments used when positioning mathematical scripts. |
| Italic correction | A font-specified horizontal adjustment used in mathematical layout, particularly when positioning superscripts. It is not necessarily equal to the glyph's overhang. |
| Math axis | The horizontal reference line around which mathematical operators and fraction bars are vertically positioned. |
| MATH table | The OpenType font table containing mathematical layout constants, glyph-specific metrics and information for constructing extensible mathematical symbols. |

**Fundamental distinction: advance width determines logical positioning; the bounding box determines visible ink extent.**