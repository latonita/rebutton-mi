# Regenerates Rebutton's launcher icon, adaptive-icon foreground and TV banner with System.Drawing.
# Usage: powershell -File tools\make-art.ps1
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName System.Drawing
$res = Join-Path (Split-Path $PSScriptRoot -Parent) "res"

function New-RoundRect([float]$x, [float]$y, [float]$w, [float]$h, [float]$r) {
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $d = 2 * $r
    $p.AddArc($x, $y, $d, $d, 180, 90)
    $p.AddArc($x + $w - $d, $y, $d, $d, 270, 90)
    $p.AddArc($x + $w - $d, $y + $h - $d, $d, $d, 0, 90)
    $p.AddArc($x, $y + $h - $d, $d, $d, 90, 90)
    $p.CloseFigure()
    return $p
}

# Draws the mark (remote + circular "rebind" arrow) centred at (cx, cy), s = overall size in px.
function Draw-Mark($g, [float]$cx, [float]$cy, [float]$s) {
    # Remote silhouette
    $rw = $s * 0.36; $rh = $s * 0.80
    $rx = $cx - $s * 0.24; $ry = $cy - $rh / 2
    $body = New-RoundRect $rx $ry $rw $rh ($rw * 0.42)
    $g.FillPath((New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 245, 247, 250))), $body)
    $dark = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 38, 50, 72))
    # D-pad ring
    $dr = $rw * 0.62
    $dx = $rx + ($rw - $dr) / 2; $dy = $ry + $rh * 0.10
    $g.FillEllipse($dark, $dx, $dy, $dr, $dr)
    $g.FillEllipse((New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 245, 247, 250))),
        $dx + $dr * 0.32, $dy + $dr * 0.32, $dr * 0.36, $dr * 0.36)
    # Two small keys
    $kr = $rw * 0.20
    $g.FillEllipse($dark, $rx + $rw * 0.22, $ry + $rh * 0.47, $kr, $kr)
    $g.FillEllipse($dark, $rx + $rw * 0.58, $ry + $rh * 0.47, $kr, $kr)
    # Highlighted app buttons (the ones Rebutton remaps)
    $app = New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 255, 152, 0))
    $bw = $rw * 0.56; $bh = $rh * 0.075
    $g.FillPath($app, (New-RoundRect ($rx + ($rw - $bw) / 2) ($ry + $rh * 0.64) $bw $bh ($bh / 2)))
    $g.FillPath($app, (New-RoundRect ($rx + ($rw - $bw) / 2) ($ry + $rh * 0.76) $bw $bh ($bh / 2)))

    # Circular "rebind" arrow around the lower right
    $ar = $s * 0.40
    $acx = $cx + $s * 0.14; $acy = $cy + $s * 0.10
    $pen = New-Object System.Drawing.Pen ([System.Drawing.Color]::FromArgb(255, 255, 193, 7)), ($s * 0.075)
    $pen.StartCap = [System.Drawing.Drawing2D.LineCap]::Round
    $g.DrawArc($pen, $acx - $ar / 2, $acy - $ar / 2, $ar, $ar, 200, 250)
    # Arrow head at the end of the arc (angle 90 deg = bottom)
    $end = (200 + 250) * [Math]::PI / 180
    $ex = $acx + [Math]::Cos($end) * $ar / 2; $ey = $acy + [Math]::Sin($end) * $ar / 2
    $tx = -[Math]::Sin($end); $ty = [Math]::Cos($end)   # tangent (direction of travel)
    $nx = [Math]::Cos($end); $ny = [Math]::Sin($end)    # normal
    $h = $s * 0.13
    $pts = @(
        (New-Object System.Drawing.PointF ([float]($ex + $tx * $h)), ([float]($ey + $ty * $h))),
        (New-Object System.Drawing.PointF ([float]($ex + $nx * $h * 0.75)), ([float]($ey + $ny * $h * 0.75))),
        (New-Object System.Drawing.PointF ([float]($ex - $nx * $h * 0.75)), ([float]($ey - $ny * $h * 0.75)))
    )
    $g.FillPolygon((New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(255, 255, 193, 7))), $pts)
}

function New-Canvas([int]$w, [int]$h) {
    $bmp = New-Object System.Drawing.Bitmap $w, $h, ([System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAliasGridFit
    $g.Clear([System.Drawing.Color]::Transparent)
    return @($bmp, $g)
}

function Fill-Background($g, [int]$w, [int]$h, [float]$radius) {
    $rect = New-Object System.Drawing.RectangleF 0, 0, $w, $h
    $grad = New-Object System.Drawing.Drawing2D.LinearGradientBrush $rect,
        ([System.Drawing.Color]::FromArgb(255, 21, 101, 192)), ([System.Drawing.Color]::FromArgb(255, 13, 40, 110)), 45.0
    if ($radius -gt 0) { $g.FillPath($grad, (New-RoundRect 0 0 $w $h $radius)) } else { $g.FillRectangle($grad, $rect) }
}

function Save($bmp, [string]$path) {
    New-Item -ItemType Directory -Force (Split-Path $path -Parent) | Out-Null
    $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    $bmp.Dispose()
    Write-Host "Wrote $path"
}

# Legacy launcher icon, 96 px (48 dp at xhdpi) and 192 px (xxxhdpi)
foreach ($pair in @(@(96, "mipmap-xhdpi"), @(192, "mipmap-xxxhdpi"))) {
    $n = $pair[0]
    $c = New-Canvas $n $n; $bmp = $c[0]; $g = $c[1]
    Fill-Background $g $n $n ($n * 0.22)
    Draw-Mark $g ($n / 2) ($n / 2) ($n * 0.78)
    $g.Dispose()
    Save $bmp "$res\$($pair[1])\ic_launcher.png"
}

# Adaptive-icon foreground: 108 dp = 216 px at xhdpi; keep the mark inside the 66 dp safe zone.
$c = New-Canvas 216 216; $bmp = $c[0]; $g = $c[1]
Draw-Mark $g 108 108 128
$g.Dispose()
Save $bmp "$res\drawable-xhdpi\ic_launcher_foreground.png"

# TV banner 320x180 (160x90 dp at xhdpi)
$c = New-Canvas 320 180; $bmp = $c[0]; $g = $c[1]
Fill-Background $g 320 180 0
Draw-Mark $g 72 90 124
$font = New-Object System.Drawing.Font "Segoe UI Semibold", 34, ([System.Drawing.FontStyle]::Bold), ([System.Drawing.GraphicsUnit]::Pixel)
$fmt = New-Object System.Drawing.StringFormat
$fmt.LineAlignment = [System.Drawing.StringAlignment]::Center
$g.DrawString("Rebutton", $font, [System.Drawing.Brushes]::White, (New-Object System.Drawing.RectangleF 136, 0, 184, 180), $fmt)
$g.Dispose()
Save $bmp "$res\drawable-xhdpi\banner.png"
