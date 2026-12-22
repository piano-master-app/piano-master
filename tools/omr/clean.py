"""拍照预处理：拉平光照，去掉背面透字，保留清晰的墨迹。用法: clean.py 输入 输出 [放大倍数]"""
import sys, cv2, numpy as np
img=cv2.imread(sys.argv[1]); scale=float(sys.argv[3]) if len(sys.argv)>3 else 1.0
if scale!=1: img=cv2.resize(img,None,fx=scale,fy=scale,interpolation=cv2.INTER_CUBIC)
g=cv2.cvtColor(img,cv2.COLOR_BGR2GRAY).astype(np.float32)
k=int(min(g.shape)/18)|1
# 纸面亮度：先取局部最亮（抹掉细墨迹），再平滑
paper=cv2.GaussianBlur(cv2.dilate(g,np.ones((k,k),np.uint8)),(0,0),k)
n=np.clip(g/paper,0,1)                    # 1 = 纸，越小越黑
ink=1-n
strong=np.percentile(ink,99.5)            # 正面墨迹的深度
print('墨迹深度 %.2f'%strong)
# 透字的深度通常不到正面墨迹的四成：低于下限变白，高于上限变黑，中间平滑过渡
lo,hi=0.36*strong,0.62*strong
out=1-np.clip((ink-lo)/(hi-lo),0,1)
cv2.imwrite(sys.argv[2],(out*255).astype(np.uint8))
