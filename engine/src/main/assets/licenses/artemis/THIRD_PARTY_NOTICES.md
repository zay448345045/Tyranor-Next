# Third-party notices

The `third_party/` components are distributed under their **own** licenses,
which are independent of the GPL-3.0 license applied to this project's
own source code under `src/`, `CMakeLists.txt`, and the documentation.

## lua-5.1.5 (`third_party/lua-5.1.5/`)
- License: MIT
- Copyright (C) 1994-2012 Lua.org, PUC-Rio
- See `third_party/lua-5.1.5/doc/*.html` for the full license text.
- Vendored source with one local patch: `src/loslib.c` remaps `system` to a
  stub that returns -1 when building for iOS (`TARGET_OS_IPHONE` only), because
  the iOS SDK marks `system` unavailable. `os.execute` keeps its API surface
  and reports failure instead. The `lua.c`/`luac.c` standalone interpreters are
  excluded from the build.

## stb_vorbis (`third_party/stb_vorbis/stb_vorbis.c`)
- Author: Sean Barrett (nothings.org)
- License: dual public-domain / MIT (see the file header comment).
- Vendored as-is; used for Ogg Vorbis decoding.

## bc7decomp (`src/render/bc7decomp.{h,cpp}`)
- Author: Richard Geldreich, Jr. (richgel999), 2020-03-31
- Upstream: https://github.com/richgel999/bc7enc
- License: dual MIT / public domain (full text at the end of `bc7decomp.cpp`).
- Vendored as-is; used to decode BC7/BPTC E-mote texture atlases.

## External build dependencies (not vendored)
- **zlib** — required for native save (BOWS/ARCV), PSB/MDF and PNG snapshots.
  zlib license.
- **FFmpeg** (libavformat/libavcodec/libavutil/libswscale/libswresample) —
  optional (`ARTC_ENABLE_FFMPEG`); used only for movie playback. Distributed
  under its own LGPL/GPL terms depending on the build configuration.

## Embedded components — license texts

### Lua 5.1.5

```text
Copyright (C) 1994-2012 Lua.org, PUC-Rio.  All rights reserved.

Permission is hereby granted, free of charge, to any person obtaining
a copy of this software and associated documentation files (the
"Software"), to deal in the Software without restriction, including
without limitation the rights to use, copy, modify, merge, publish,
distribute, sublicense, and/or sell copies of the Software, and to
permit persons to whom the Software is furnished to do so, subject to
the following conditions:

The above copyright notice and this permission notice shall be
included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.
IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY
CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT,
TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE
SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
```

### stb_image, stb_truetype and stb_vorbis

```text
Copyright (c) 2017 Sean Barrett
Permission is hereby granted, free of charge, to any person obtaining a copy of
this software and associated documentation files (the "Software"), to deal in
the Software without restriction, including without limitation the rights to
use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies
of the Software, and to permit persons to whom the Software is furnished to do
so, subject to the following conditions:
The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.
THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

### bc7decomp

```text
Copyright(c) 2020 Richard Geldreich, Jr.
Permission is hereby granted, free of charge, to any person obtaining a copy of
this software and associated documentation files(the "Software"), to deal in
the Software without restriction, including without limitation the rights to
use, copy, modify, merge, publish, distribute, sublicense, and / or sell copies
of the Software, and to permit persons to whom the Software is furnished to do
so, subject to the following conditions :
The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.
THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```
