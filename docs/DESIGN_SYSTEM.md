# Design system

The launcher and wordmark use hot pink `#F53CA0` and electric lime `#D4F83D`. The home background starts from `#0D0D11` and adds a subtle dot texture. The folder accents are pink for Scan and Compress, lime for Resize, violet for Convert, orange for Merge & Split and blue for More Tools.

Folders use layered Compose Canvas silhouettes, color gradients, off-white paper, a protruding tab, rim highlights and an original line glyph. Text sits on a dark translucent panel. Gradient rendering keeps the art consistent across the supported API range. Folder scale feedback follows the system animation duration scale. Haptics are optional and disabled by default.

Space Grotesk is used for headings, Manrope for body text and JetBrains Mono for numbers and technical labels. The grid responds to available width and font scale, moving from one to two or three columns without forcing text to fit smaller type. Interactive icons are 48 dp and decorative canvas elements carry no accessibility descriptions.

The two authoritative reference images were named in the attached specification. The available attachment contained text only. This implementation follows the written direction. See [reference status](design/references/README.md).
