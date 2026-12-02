$python = Get-Command python -ErrorAction Stop
& $python.Source (Join-Path $PSScriptRoot 'fixture.py') 'f02' @args
exit $LASTEXITCODE
