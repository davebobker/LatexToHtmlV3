var samples = new String[]{
  "{a: `hello#1`}",
  "{a: `{#1}`}",
  "{enumitem.sty.setlist: {definition: `{  \\@ifstar{\\enit@setlist\\@ne}{\\enit@setlist\\z@}}`, type: newcommand}}",
  "{relsize.sty.smaller: {definition: `[1][\\@ne]{\\relsize{-#1}}`, type: DeclareRobustCommand}}",
  "{latex.ltx.arabic: {definition: `#1{\\expandafter\\@arabic\\csname c@#1\\endcsname}`, type: def}}"
};
for (String s : samples) {
  try {
    var m = dsb.io5.Misc.qjsonParse(s);
    System.out.println("OK " + m.keySet() + " :: " + s);
  } catch (Throwable ex) {
    System.out.println("FAIL " + ex + " :: " + s);
  }
}
/exit
