package wabridge

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"image"
	"image/jpeg"
	"mime"
	"os"
	"path/filepath"
	"strings"
)

func jsonUnmarshal(s string, v any) error {
	return json.Unmarshal([]byte(s), v)
}

func b64dec(s string) ([]byte, error) {
	if s == "" {
		return nil, nil
	}
	return base64.StdEncoding.DecodeString(s)
}

// guessMime keeps the sent mimetype sane when the picker hands us a bare path.
func guessMime(filename, kind string) string {
	if ext := filepath.Ext(filename); ext != "" {
		if m := mime.TypeByExtension(ext); m != "" {
			return m
		}
	}
	switch kind {
	case "image":
		return "image/jpeg"
	case "video", "gif":
		return "video/mp4"
	case "audio", "voice":
		return "audio/ogg"
	case "sticker":
		return "image/webp"
	default:
		return "application/octet-stream"
	}
}

// imageMeta decodes the image header for dimensions and builds a small JPEG
// thumbnail. WhatsApp clients show that thumbnail instantly instead of a grey
// placeholder, so it is worth the few lines.
func imageMeta(data []byte) (uint32, uint32, []byte) {
	img, _, err := image.Decode(bytes.NewReader(data))
	if err != nil {
		return 0, 0, nil
	}
	b := img.Bounds()
	w, h := uint32(b.Dx()), uint32(b.Dy())
	return w, h, thumbJPEG(img, 72)
}

func thumbJPEG(src image.Image, maxSide int) []byte {
	b := src.Bounds()
	sw, sh := b.Dx(), b.Dy()
	if sw <= 0 || sh <= 0 {
		return nil
	}
	tw, th := sw, sh
	if sw > maxSide || sh > maxSide {
		if sw >= sh {
			tw = maxSide
			th = int(float64(sh) * float64(maxSide) / float64(sw))
		} else {
			th = maxSide
			tw = int(float64(sw) * float64(maxSide) / float64(sh))
		}
	}
	if th < 1 {
		th = 1
	}
	if tw < 1 {
		tw = 1
	}
	dst := image.NewRGBA(image.Rect(0, 0, tw, th))
	for y := 0; y < th; y++ {
		sy := b.Min.Y + y*sh/th
		for x := 0; x < tw; x++ {
			sx := b.Min.X + x*sw/tw
			dst.Set(x, y, src.At(sx, sy))
		}
	}
	var buf bytes.Buffer
	if err := jpeg.Encode(&buf, dst, &jpeg.Options{Quality: 55}); err != nil {
		return nil
	}
	if buf.Len() > 24*1024 {
		return nil
	}
	return buf.Bytes()
}

// mediaFileName builds a collision-free, extension-correct name under mediaDir.
func (c *Client) mediaFileName(msgID, mimetype, kind string) string {
	ext := extForMime(mimetype, kind)
	safe := strings.NewReplacer("/", "_", "\\", "_", ":", "_", "..", "_").Replace(msgID)
	if safe == "" {
		safe = fmt.Sprintf("media-%d", os.Getpid())
	}
	return filepath.Join(c.mediaDir, safe+ext)
}

func extForMime(mimetype, kind string) string {
	if exts, _ := mime.ExtensionsByType(mimetype); len(exts) > 0 {
		return exts[0]
	}
	switch kind {
	case "image":
		return ".jpg"
	case "video", "gif":
		return ".mp4"
	case "audio", "voice":
		return ".ogg"
	case "sticker":
		return ".webp"
	default:
		return ".bin"
	}
}
