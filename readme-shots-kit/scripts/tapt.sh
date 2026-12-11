# tap the element whose text or desc equals $1 (first match)
export PATH=$PATH:/root/android-sdk/platform-tools
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
xy=$(adb shell cat /sdcard/ui.xml | python3 -c "
import sys,re
s=sys.stdin.read(); want=sys.argv[1]
for m in re.finditer(r'<node [^>]*>',s):
    n=m.group(0); t=re.search(r'text=\"([^\"]*)\"',n).group(1); d=re.search(r'content-desc=\"([^\"]*)\"',n).group(1)
    if want in (t,d):
        a=list(map(int,re.findall(r'\d+',re.search(r'bounds=\"([^\"]*)\"',n).group(1)))); print((a[0]+a[2])//2,(a[1]+a[3])//2); break
" "$1")
echo "tap $1 -> $xy"; [ -n "$xy" ] && adb shell input tap $xy
