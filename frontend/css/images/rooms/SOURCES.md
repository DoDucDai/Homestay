# Room illustrations

AI-generated room posters supplied by the user on 2026-11-03 from
Downloads `file` and `file (1)`. Six duplicate files were omitted by SHA-256.
`sources.json` records the original filenames and room numbers printed on them.

The original WebP posters are preserved as source artwork. Room cards and galleries
use the interior crops in `scenes/`, with no poster price table. Cover crops are
encoded at 384 and 768 pixels wide. Individual gallery angles are cropped from
the corresponding artwork and loaded lazily.

Room numbers map to matching `Pxxx` and `DEMO-Pxxx` codes. Unknown numbers keep
the existing placeholder instead of borrowing an unrelated room's illustration.
These are labelled AI illustrations; booking prices and availability come from
the application database.
