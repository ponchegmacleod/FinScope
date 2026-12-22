# Windows personal signing key. Never print the password or send it on a command line.
function Initialize-FinScopeSigning {
    if ($env:FINSCOPE_KEYSTORE -or $env:FINSCOPE_PASSWORD) {
        if (-not ($env:FINSCOPE_KEYSTORE -and $env:FINSCOPE_PASSWORD -and
            (Test-Path -LiteralPath $env:FINSCOPE_KEYSTORE -PathType Leaf))) {
            throw 'Set both FINSCOPE_KEYSTORE (existing file) and FINSCOPE_PASSWORD, or neither.'
        }
        $env:FINSCOPE_KEYSTORE = (Resolve-Path -LiteralPath $env:FINSCOPE_KEYSTORE).Path
        return
    }
    $folder = Join-Path $env:LOCALAPPDATA 'FinScopeSigning'
    $keystore = Join-Path $folder 'finscope.p12'
    $protected = Join-Path $folder 'password.dpapi'
    if (-not (Test-Path -LiteralPath $folder)) {
        $null = New-Item -ItemType Directory -Path $folder -ErrorAction Stop
    }
    $item = Get-Item -LiteralPath $folder -Force
    if (!$item.PSIsContainer -or ($item.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw 'Expected a regular directory for signing files.'
    }
    $owner = [Security.Principal.WindowsIdentity]::GetCurrent().User
    $acl = Get-Acl -LiteralPath $folder
    if ($acl.GetOwner([Security.Principal.SecurityIdentifier]) -ne $owner) {
        throw 'The signing directory must belong to this Windows user.'
    }
    if (!(Test-Path -LiteralPath $keystore) -and !(Test-Path -LiteralPath $protected)) {
        if (@(Get-ChildItem -LiteralPath $folder -Force).Count) { throw 'Unexpected files in signing directory.' }
        $rules = New-Object Security.AccessControl.DirectorySecurity
        $rules.SetAccessRuleProtection($true, $false)
        $rules.SetOwner($owner)
        $rule = New-Object Security.AccessControl.FileSystemAccessRule(
            $owner, 'FullControl', 'ContainerInherit, ObjectInherit', 'None', 'Allow')
        $rules.AddAccessRule($rule)
        Set-Acl -LiteralPath $folder -AclObject $rules
        $bytes = New-Object byte[] 36
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try {
            $rng.GetBytes($bytes)
            $env:FINSCOPE_PASSWORD = [Convert]::ToBase64String($bytes)
        } finally {
            $rng.Dispose()
            [Array]::Clear($bytes, 0, $bytes.Length)
        }
        $pass = ConvertTo-SecureString $env:FINSCOPE_PASSWORD -AsPlainText -Force
        try {
            $encrypted = ConvertFrom-SecureString $pass
            [IO.File]::WriteAllText($protected, $encrypted, [Text.Encoding]::ASCII)
        } finally {
            $pass.Dispose()
        }
        $keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
        & $keytool -genkeypair -alias finscope -keystore $keystore -storetype PKCS12 -keyalg RSA -keysize 3072 -sigalg SHA256withRSA -validity 12000 -dname 'CN=FinScope Personal, O=FinScope' -storepass:env FINSCOPE_PASSWORD -keypass:env FINSCOPE_PASSWORD -noprompt
        if ($LASTEXITCODE -ne 0) { throw 'Local keystore creation failed.' }
    } else {
        if (!(Test-Path -LiteralPath $keystore -PathType Leaf) -or !(Test-Path -LiteralPath $protected -PathType Leaf)) {
            throw 'The personal signing pair is incomplete. Restore the original key and password, do not overwrite either file.'
        }
        $pass = ConvertTo-SecureString ([IO.File]::ReadAllText($protected))
        try {
            $env:FINSCOPE_PASSWORD = [System.Net.NetworkCredential]::new('', $pass).Password
        } finally {
            $pass.Dispose()
        }
    }
    $env:FINSCOPE_KEYSTORE = $keystore
}
