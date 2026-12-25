//! 高斯模糊主题核心（自研）：一维高斯核 + 可分离模糊参数。
//! Kotlin 侧用 Compose blur / RenderEffect 渲染，参数由这里计算。

/// 生成归一化一维高斯核，radius 为像素半径，sigma 自动取 radius/2。
pub fn kernel(radius: usize) -> Vec<f32> {
    if radius == 0 { return vec![1.0]; }
    let sigma = (radius as f32) / 2.0;
    let mut k: Vec<f32> = (0..=radius * 2)
        .map(|i| {
            let x = i as f32 - radius as f32;
            (-x * x / (2.0 * sigma * sigma)).exp()
        })
        .collect();
    let sum: f32 = k.iter().sum();
    for v in &mut k { *v /= sum; }
    k
}

/// 高斯主题参数：模糊半径（dp）、饱和度提升、表面不透明度。
pub struct GaussParams { pub blur_dp: f32, pub saturation: f32, pub alpha: f32 }

pub fn params(dark: bool) -> GaussParams {
    if dark {
        GaussParams { blur_dp: 28.0, saturation: 1.4, alpha: 0.55 }
    } else {
        GaussParams { blur_dp: 24.0, saturation: 1.5, alpha: 0.62 }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn kernel_normalized() {
        let k = kernel(12);
        assert_eq!(k.len(), 25);
        assert!((k.iter().sum::<f32>() - 1.0).abs() < 1e-5);
        assert!(k[12] > k[0]);
    }
}
