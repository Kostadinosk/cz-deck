#!/bin/sh
# Starts a throwaway "device" for the integration tests: sshd on 127.0.0.1:2222 with a sudo user.
# Run only in a disposable Linux container, as root. Prints the environment to export.
set -e
id cztest >/dev/null 2>&1 || useradd -m -s /bin/bash cztest
echo 'cztest:cz-test-pass' | chpasswd
echo 'cztest ALL=(ALL) ALL' > /etc/sudoers.d/cztest
chmod 440 /etc/sudoers.d/cztest
mkdir -p /run/sshd /tmp/czsshd
ssh-keygen -A >/dev/null
ssh-keygen -q -t ed25519 -N '' -f /tmp/czsshd/client <<K >/dev/null 2>&1 || true
n
K
install -d -m 700 -o cztest -g cztest /home/cztest/.ssh
install -m 600 -o cztest -g cztest /tmp/czsshd/client.pub /home/cztest/.ssh/authorized_keys
[ -f /tmp/czsshd/pid ] && kill "$(cat /tmp/czsshd/pid)" 2>/dev/null || true
/usr/sbin/sshd -p 2222 -o ListenAddress=127.0.0.1 -o PidFile=/tmp/czsshd/pid -o PasswordAuthentication=yes
echo "export CZ_TEST_SSH=127.0.0.1:2222 CZ_TEST_KEY=/tmp/czsshd/client"
