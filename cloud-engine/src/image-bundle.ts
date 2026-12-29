import { execFile } from 'node:child_process';
import fs from 'node:fs';
import { promisify } from 'node:util';

const execFileAsync = promisify(execFile);

const PYTHON_LOSSLESS_PDF_SCRIPT = `
import sys, os, json
from io import BytesIO

args = json.loads(sys.argv[1])
image_paths = args["images"]
out_pdf = args["outPdf"]

import img2pdf
from PIL import Image, ImageOps

prepared = []
temp_files = []

def needs_pillow_normalize(path):
    try:
        with Image.open(path) as im:
            fmt = (im.format or "").upper()
            mode = im.mode
            # img2pdf handles JPEG/PNG(no alpha)/TIFF/GIF losslessly; WebP or alpha PNG needs lossless RGB normalization
            if fmt == "WEBP" or mode in ("RGBA", "LA", "PA") or (mode == "P" and "transparency" in im.info):
                return True
            return False
    except Exception:
        return True

try:
    for idx, p in enumerate(image_paths):
        if not os.path.exists(p) or os.path.getsize(p) == 0:
            continue
        if not needs_pillow_normalize(p):
            prepared.append(p)
        else:
            with Image.open(p) as im:
                im = ImageOps.exif_transpose(im)
                if im.mode in ("RGBA", "LA", "PA") or (im.mode == "P" and "transparency" in im.info):
                    bg = Image.new("RGB", im.size, (255, 255, 255))
                    rgba = im.convert("RGBA")
                    bg.paste(rgba, mask=rgba.split()[-1])
                    out_im = bg
                else:
                    out_im = im.convert("RGB")
                tmp_png = p + ".norm.png"
                out_im.save(tmp_png, format="PNG", optimize=False)
                prepared.append(tmp_png)
                temp_files.append(tmp_png)

    if not prepared:
        raise RuntimeError("NO_VALID_IMAGES")

    # rotation=img2pdf.Rotation.ifvalid respects EXIF orientation losslessly without re-encoding JPEG bytes
    with open(out_pdf, "wb") as f:
        f.write(img2pdf.convert(prepared, rotation=img2pdf.Rotation.ifvalid))
finally:
    for tf in temp_files:
        try:
            os.remove(tf)
        except Exception:
            pass
`;

const PYTHON_LOSSLESS_ZIP_SCRIPT = `
import sys, os, json, zipfile

args = json.loads(sys.argv[1])
entries = args["entries"]
out_zip = args["outZip"]

used = set()
with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_STORED) as zf:
    for item in entries:
        p = item["path"]
        name = item["name"]
        if not os.path.exists(p) or os.path.getsize(p) == 0:
            continue
        base, ext = os.path.splitext(name)
        candidate = name
        n = 2
        while candidate.lower() in used:
            candidate = f"{base}_{n}{ext}"
            n += 1
        used.add(candidate.lower())
        zf.write(p, arcname=candidate)
`;

export async function buildLosslessPdfFromFiles(
  imagePaths: string[],
  outPdfPath: string
): Promise<{ sizeBytes: number }> {
  if (imagePaths.length === 0) throw new Error('NO_IMAGES_TO_MERGE');
  await execFileAsync(
    'python3',
    ['-c', PYTHON_LOSSLESS_PDF_SCRIPT, JSON.stringify({ images: imagePaths, outPdf: outPdfPath })],
    { maxBuffer: 10 * 1024 * 1024 }
  );
  const stat = fs.statSync(outPdfPath);
  if (!stat.isFile() || stat.size === 0) throw new Error('PDF_BUILD_EMPTY');
  return { sizeBytes: stat.size };
}

export async function buildLosslessZipFromFiles(
  entries: Array<{ path: string; name: string }>,
  outZipPath: string
): Promise<{ sizeBytes: number }> {
  if (entries.length === 0) throw new Error('NO_FILES_TO_ZIP');
  await execFileAsync(
    'python3',
    ['-c', PYTHON_LOSSLESS_ZIP_SCRIPT, JSON.stringify({ entries, outZip: outZipPath })],
    { maxBuffer: 10 * 1024 * 1024 }
  );
  const stat = fs.statSync(outZipPath);
  if (!stat.isFile() || stat.size === 0) throw new Error('ZIP_BUILD_EMPTY');
  return { sizeBytes: stat.size };
}
