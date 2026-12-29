# Files of the dashboard

The hub serves the files that `DashboardFile.kt` lists. The colours, shapes and type styles in
`style.css` come from `Theme.kt` and `Type.kt` in `:core:designsystem`. Change them together.

The hub puts the font into `style.css` when it starts. A browser draws nothing before it has the
styles, so no page shows another font first.

`google_sans_flex.woff2` is a small part of the font in `:core:designsystem`: 79 KB instead of 4.2 MB.
It has the Latin characters, and only the axes that `style.css` uses. To make it again:

```bash
FONT=core/designsystem/src/main/res/font/google_sans_flex.ttf
uvx --from 'fonttools[woff]' fonttools varLib.instancer "$FONT" \
  wght=400:800 wdth=100:112 ROND=0:100 opsz=18 GRAD=0 slnt=0 -o part.ttf
uvx --from 'fonttools[woff]' pyftsubset part.ttf --flavor=woff2 \
  --unicodes='U+0020-007E,U+00A0-017F,U+2013,U+2014,U+2018-201E,U+2022,U+2026,U+20AC,U+2212' \
  --layout-features='kern,liga,calt,ccmp,locl,mark,mkmk,tnum' \
  --output-file=hub/server/src/main/resources/dashboard/google_sans_flex.woff2
```

The font has the SIL Open Font License, in `google_sans_flex_OFL.txt`.
