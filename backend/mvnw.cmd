@echo off
rem Use Maven 3.9.9 installed on Windows; the Unix launcher downloads its pinned distribution.
where mvn >nul 2>nul || (echo Install Apache Maven 3.9.9 and Java 21 & exit /b 1)
mvn %*
