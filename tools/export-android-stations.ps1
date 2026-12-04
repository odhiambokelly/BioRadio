# Copies the station list from index.html into the Android app (assets/stations.json),
# so the app and the website always play the same stations.
# Run after changing stations:  powershell -ExecutionPolicy Bypass -File tools\export-android-stations.ps1
$ErrorActionPreference = 'Stop'
$SiteUrl = 'https://odhiambokelly.github.io/BioRadio/'
$Root = Split-Path -Parent $PSScriptRoot
$utf8 = New-Object System.Text.UTF8Encoding $false
$html = [IO.File]::ReadAllText((Join-Path $Root 'index.html'), $utf8)
$m = [regex]::Match($html, '<script id="stationData" type="application/json">([\s\S]*?)</script>')
if (-not $m.Success) { throw 'stationData block not found' }
$data = ($m.Groups[1].Value -replace '<\\/', '</') | ConvertFrom-Json

$out = New-Object System.Collections.Generic.List[object]
foreach ($g in $data) {
    foreach ($s in $g.s) {
        $logo = if ($s[4]) { $SiteUrl + 'logos/' + $s[4] } else { $null }
        # Car artwork made by tools/build-artwork.py (same naming rule): the logo's name, or country code + station name.
        $art = if ($s[4]) { ($s[4] -replace '\.[a-z]+$', '') + '.webp' } else { $g.cc.ToLower() + '-' + (($s[0].ToLower() -replace '[^a-z0-9]+', '-').Trim('-')) + '.webp' }
        $out.Add([ordered]@{
            country = $g.c; cc = $g.cc; name = $s[0]; genre = $s[1]; freq = $s[2];
            url = $s[3]; low = $s[5]; logo = $logo; kbps = $s[6]; art = $art
        })
    }
}
$dir = Join-Path $Root 'android\app\src\main\assets'
New-Item -ItemType Directory -Force $dir | Out-Null
$json = ConvertTo-Json -InputObject $out.ToArray() -Depth 4 -Compress
[IO.File]::WriteAllText((Join-Path $dir 'stations.json'), $json, $utf8)
"exported $($out.Count) stations to android\app\src\main\assets\stations.json"

# Country flags go into the app too, so the country list shows them with no download.
$flagDir = Join-Path $dir 'flags'
New-Item -ItemType Directory -Force $flagDir | Out-Null
Copy-Item -Path (Join-Path $Root 'flags\*.png') -Destination $flagDir -Force
"copied $((Get-ChildItem $flagDir -Filter *.png).Count) flags"

# The same list is published on the website, so the app's Refresh button can download it.
Copy-Item -Path (Join-Path $dir 'stations.json') -Destination (Join-Path $Root 'app-stations.json') -Force
"published app-stations.json on the website"
