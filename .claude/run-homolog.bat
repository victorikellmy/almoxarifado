@echo off
set "TEMP=C:\gtmp"
set "TMP=C:\gtmp"
set "JAVA_HOME=C:\Program Files\Eclipse Adoptium\jdk-21.0.12.101-hotspot"
cd /d "%~dp0.."
rem Login pela rede (AD FPTO.LOCAL, 192.168.13.40): victorikellmy entra com a senha do Windows.
set "AD_HABILITADO=true"
set "AD_CERTIFICADO_CA=config\ad-dc01-fpto.pem"
call .\gradlew.bat bootRun --args="--spring.profiles.active=homolog --server.port=8080"
