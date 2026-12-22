param(
    [ValidateSet("Start","Test","Review","Status","Stop","CopyKey")][string]$Action = "Start",
    [string]$Path,
    [switch]$GitHubApp
)
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
$dir = Join-Path $env:LOCALAPPDATA "CodeAnalyzerReview"
$file = Join-Path $dir "local.env"
$api = "http://127.0.0.1:8081/v1"
$compose = @("compose","-p","code-review-local","--env-file",$file,
    "-f",(Join-Path $root "compose.review.yml"),"-f",(Join-Path $root "compose.local.yml"))
if ($GitHubApp) {
    $githubFile = Join-Path $dir "github.env"
    if (-not (Test-Path -LiteralPath $githubFile -PathType Leaf)) {
        throw "Configure $githubFile first. See docs/github-app.md."
    }
    $compose += @("--env-file",$githubFile,"-f",(Join-Path $root "compose.github.yml"))
}

function New-ReviewLocalSecret {
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
    return [BitConverter]::ToString($bytes).Replace("-","").ToLowerInvariant()
}

function Invoke-ReviewCompose {
    & docker @compose @args
    if ($LASTEXITCODE -ne 0) { throw "Docker Compose failed. Check Docker Desktop and port 8081." }
}

if (-not (Test-Path -LiteralPath $file)) {
    if ($Action -ne "Start") { throw "Run Start first." }
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $token = New-ReviewLocalSecret
    $sha = [Security.Cryptography.SHA256]::Create()
    try { $hash = [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($token))).Replace("-","").ToLowerInvariant() }
    finally { $sha.Dispose() }
    @("REVIEW_DB_PASSWORD=$(New-ReviewLocalSecret)", "REVIEW_QUEUE_KEY=$(New-ReviewLocalSecret)",
      "REVIEW_KEY_HASHES=$hash", "LOCAL_CLIENT_KEY=$token", "REVIEW_PORT=8081") |
        Set-Content -Encoding ASCII -LiteralPath $file
}

# Override any inherited credentials in this process only, then restore them on exit.
$values = Get-Content -Raw -LiteralPath $file | ConvertFrom-StringData
if ($Action -eq "CopyKey") {
    Set-Clipboard -Value $values.LOCAL_CLIENT_KEY
    Write-Host "Local review API key copied. Paste it into the API key dialog, then clear your clipboard."
    return
}
$previous = @{}
try {
    foreach ($name in $values.Keys) {
        if ($name -eq "LOCAL_CLIENT_KEY") { continue }
        $previous[$name] = [Environment]::GetEnvironmentVariable($name,"Process")
        [Environment]::SetEnvironmentVariable($name,$values[$name],"Process")
    }
    if ($Action -eq "Stop") { Invoke-ReviewCompose down; return }
    if ($Action -eq "Status") { Invoke-ReviewCompose ps; return }
    if ($Action -eq "Start") {
        docker volume create code-review-local_ollama | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Start Docker Desktop in Linux container mode." }
        Invoke-ReviewCompose up -d --build --wait
        $installed = Invoke-ReviewCompose exec -T ollama ollama list
        if (-not ($installed -match 'qwen2\.5-coder:1\.5b\s')) {
            Invoke-ReviewCompose exec -T ollama ollama pull qwen2.5-coder:1.5b
        }
        for ($i=0; $i -lt 45; $i++) {
            try {
                $health = Invoke-RestMethod "$api/health" -TimeoutSec 3
                if ($health.status -eq "ok") { break }
            } catch { }
            Start-Sleep -Seconds 1
        }
        if ($health.status -ne "ok") { throw "API health check failed" }
        Write-Host "Code review: http://127.0.0.1:8081/  API: $api  OpenAPI: http://127.0.0.1:8081/openapi.yaml"
        Write-Host "Private local settings: $file"
        return
    }
    $headers = @{"X-API-Key"=$values.LOCAL_CLIENT_KEY}
    if ($Action -eq "Review") {
        if (-not $Path) { throw "Pass -Path with a tracked Java or Python file." }
        $item = Get-Item -LiteralPath $Path
        if ($item.PSIsContainer -or $item.Extension -notin @(".py",".pyw",".java") -or
            ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw "Expected a regular Java or Python file." }
        $oldEncoding = [Console]::OutputEncoding
        try {
            [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
            $repo = git -C $item.DirectoryName rev-parse --show-toplevel
            if ($LASTEXITCODE -ne 0) { throw "Expected a Git working tree." }
            $relative = git -C $repo --literal-pathspecs -c core.quotepath=false ls-files --full-name --error-unmatch -- $item.FullName
            if ($LASTEXITCODE -ne 0 -or -not $relative) { throw "Expected one tracked file." }
            $diff = git -C $repo --literal-pathspecs diff --no-color --no-textconv --no-ext-diff HEAD -- $relative
            if ($LASTEXITCODE -ne 0 -or -not $diff) { throw "No changes relative to HEAD." }
        } finally { [Console]::OutputEncoding = $oldEncoding }
        $content = [IO.File]::ReadAllText($item.FullName,[Text.UTF8Encoding]::new($false,$true))
        $inputFile = @{path=$relative; content=$content; patch=($diff -join "`n") + "`n"}
    } else {
        $inputFile = @{path="math_utils.py"; content="def mean(values):`n    return sum(values) / len(values)`n"
            patch="@@ -0,0 +1,2 @@`n+def mean(values):`n+    return sum(values) / len(values)`n"}
    }
    $payload = @{files=@($inputFile); options=@{scope="changed"; llm="local"; failOn="high"}}
    if ($Action -eq "Test") { $payload.repository = "example/demo" }
    $body = $payload | ConvertTo-Json -Depth 5
    $job = Invoke-RestMethod "$api/reviews" -Method Post -Headers $headers -ContentType "application/json" -Body ([Text.Encoding]::UTF8.GetBytes($body))
    for ($i=0; $i -lt 180 -and $job.status -in @("queued","running"); $i++) {
        Start-Sleep -Seconds 1
        $job = Invoke-RestMethod "$api/reviews/$($job.id)" -Headers $headers -TimeoutSec 10
    }
    $job | ConvertTo-Json -Depth 10
    if ($job.status -ne "completed" -or $job.llm.status -ne "completed") { throw "Local review incomplete. Check llm.reason." }
} finally {
    foreach ($name in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($name,$previous[$name],"Process")
    }
}
