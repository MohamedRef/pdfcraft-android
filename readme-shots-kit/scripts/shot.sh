export PATH=$PATH:$HOME/android-sdk/platform-tools
adb exec-out screencap -p > /tmp/$1.png; python3 -c "from PIL import Image;Image.open('/tmp/$1.png').resize((360,780)).save('/tmp/$1s.png')"
