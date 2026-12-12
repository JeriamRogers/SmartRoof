$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$config = Get-Content -LiteralPath (Join-Path $project 'app\google-services.json') -Raw | ConvertFrom-Json
$key = $config.client[0].api_key[0].current_key
$projectId = $config.project_info.project_id
$account = Import-Clixml -LiteralPath (Join-Path $env:LOCALAPPDATA 'SmartRoofDemo\dispositivo.xml')
$body = @{
    email = $account.UserName
    password = $account.GetNetworkCredential().Password
    returnSecureToken = $true
} | ConvertTo-Json -Compress
try {
    $result = Invoke-RestMethod -Method Post -ContentType 'application/json' -Body $body -Uri "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=$key"
} catch {
    throw 'Firebase Authentication no emitió un token. Comprueba la red y la cuenta del dispositivo.'
}
if (!$result.idToken) { throw 'Firebase no devolvió el token temporal.' }
$token = $result.idToken
try {
    $command = "https://firestore.us-central1.rep.googleapis.com/v1/projects/$projectId/databases/(default)/documents/roof/command"
    Invoke-RestMethod -Method Get -Uri $command -Headers @{ Authorization = "Bearer $token" } | Out-Null
} catch {
    # Una orden puede no existir todavía en una base recién configurada.
    if ($_.ErrorDetails.Message -notmatch 'Document.*not found') {
        throw 'Firestore no aceptó la identidad del dispositivo. Comprueba la base y su rol.'
    }
}
Set-Clipboard -Value "TOKEN|$token"
Write-Output 'Token temporal validado con Firestore y copiado. Pégalo en el monitor serial de Wokwi y pulsa Enter.'