# Watermark AutoCut (F44)

Bộ tài nguyên watermark để chèn vào video xuất ra cho gói có `plans.watermark_enabled = true`
(GUEST, FREE). Áp trong cùng lượt encode của `VideoCutter.buildCommand` — không encode lần hai.

## Tệp

| Tệp | Kích thước | Dùng khi |
|---|---|---|
| `autocut-badge-alpha.png` | 2241×400 | Video ngang 16:9. Kéo + chữ AUTOCUT, nền trong suốt |
| `autocut-mark-alpha.png` | 556×560 | Video dọc 9:16, hoặc khi cần mark vuông không kèm chữ |
| `generate_alpha.py` | — | Sinh lại PNG từ tham số hình học |

Xem trước: `python generate_alpha.py <thư_mục_ra> [tỉ_lệ_viền]`
Ví dụ: `python generate_alpha.py out 0.048`

## Thông số đã chốt

```
Vị trí      : góc trái trên
Lề          : 1,5% chiều cao khung
Cao logo    : 6% chiều cao khung
Viền        : 4,8% chiều cao nội dung, màu #080a10
Nền         : trong suốt hoàn toàn
```

Quy ra pixel theo chiều cao khung H:

| H | Cao logo | Lề |
|---|---|---|
| 1600p | 96px | 24px |
| 1080p | 65px | 16px |
| 720p | 43px | 11px |

## Lệnh FFmpeg

```bash
H=$(ffprobe -v error -select_streams v:0 -show_entries stream=height -of csv=p=0 in.mp4)
WM_H=$(( H * 6 / 100 ))
PAD=$(( H * 15 / 1000 ))
ffmpeg -i in.mp4 -i autocut-badge-alpha.png \
  -filter_complex "[1:v]scale=-1:${WM_H}:flags=lanczos[wm];[0:v][wm]overlay=${PAD}:${PAD}:format=auto" \
  -c:v libx264 -preset veryfast -crf 22 -pix_fmt yuv420p \
  -c:a aac -b:a 128k -movflags +faststart out.mp4
```

## Cạm bẫy đã gặp — đừng lặp lại

**`ih` trong chuỗi filter là chiều cao của chính ảnh logo, không phải của video.**
`[1:v]scale=-1:ih*0.13` cho ra logo 33px chứ không phải 208px, vì `ih` = 256px (chiều cao
file PNG). Phải tính pixel tuyệt đối từ `ffprobe`, hoặc dùng `scale2ref`.

**`format=auto` là bắt buộc** trong `overlay`. Thiếu nó, vùng trong suốt của PNG thành đen.

**Không dùng SVG.** FFmpeg bản Windows (Gyan full build 9.0.1) không có decoder SVG:
`Decoding requested, but no decoder found for: svg`.

**Chữ trắng trên nền trong suốt sẽ vô hình trên khung sáng.** Đó là lý do có viền tối.
Viền quá mảnh (0,034) thì trên nền trắng chỉ còn "chữ rỗng"; quá dày (0,075) thì lỗ chữ
O/C bị lấp và nét UT dính nhau. 0,048 là điểm cân bằng đã kiểm trên nền trắng, xám, đen.

**Giãn nở alpha bằng `MaxFilter` trên canvas lớn rất chậm** (treo >10 phút với canvas 20000px).
Giãn nở ở 1/6 kích thước rồi phóng lên LANCZOS: 6 giây, viền vẫn mượt.
Khi đó đệm phải rộng gấp đôi bán kính, nếu không blur chạm góc và làm mất alpha ở góc.

## Chưa làm

- Chưa nối vào `VideoCutter` / `VideoConcat` — hiện mới là tài nguyên.
- `PlanService.requiresWatermark()` đã có nhưng **chưa được gọi ở đâu** trong code chạy thật.
- Chưa áp cho `/MergeClips`, `/Concat`, `/DownloadZip` — nếu chỉ vá `/render` thì các đường
  khác vẫn cho ra file sạch.
