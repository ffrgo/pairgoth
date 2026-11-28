#!/bin/bash

mvn versions:set -DnewVersion=$1
# the WordPress plugin follows pairgoth's version
sed -i -E "s/^( \* Version: +).*/\1$1/; s/^(const PGP_VERSION += ')[^']*'/\1$1'/" wordpress-plugin/pairgoth-publish.php
